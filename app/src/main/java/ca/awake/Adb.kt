package ca.awake

import java.io.*
import java.math.BigInteger
import java.net.*
import java.nio.*
import java.security.*
import java.security.interfaces.RSAPublicKey
import java.util.Base64

// Legacy ADB public key wire format. The private key stays inside AndroidKeyStore.
fun publicBlob(key: RSAPublicKey): ByteArray {
    val n = key.modulus
    require(n.bitLength() == 2048)
    val word = BigInteger.ONE.shiftLeft(32)
    fun little(x: BigInteger) = x.toByteArray().reversedArray().copyOf(256)
    val bytes =
        ByteBuffer.allocate(524)
            .order(ByteOrder.LITTLE_ENDIAN)
            .putInt(64)
            .putInt(n.modInverse(word).negate().toInt())
            .put(little(n))
            .put(little(BigInteger.ONE.shiftLeft(4096).mod(n)))
            .putInt(key.publicExponent.toInt())
            .array()
    return (Base64.getEncoder().encodeToString(bytes) + " Awake@Android\u0000").toByteArray()
}

fun signToken(key: PrivateKey, token: ByteArray): ByteArray {
    require(token.size == 20)
    // adbd supplies the digest itself. Prefix the SHA-1 DigestInfo before PKCS#1 signing.
    return Signature.getInstance("NONEwithRSA").run {
        initSign(key)
        update(byteArrayOf(0x30, 0x21, 0x30, 9, 6, 5, 0x2b, 0x0e, 3, 2, 0x1a, 5, 0, 4, 0x14))
        update(token)
        sign()
    }
}

class Rejected : IOException()

class ProtocolError(val reason: String) : IOException(reason)

private fun checkFrame(ok: Boolean, reason: String) {
    if (!ok) throw ProtocolError(reason)
}

internal data class Frame(val type: String, val a: Int, val b: Int, val bytes: ByteArray)

private fun ByteArray.sumBytes() = sumOf { it.toInt() and 255 }

internal fun OutputStream.frame(type: String, a: Int, b: Int, data: ByteArray = byteArrayOf()) {
    val header = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
    header
        .put(type.toByteArray())
        .putInt(a)
        .putInt(b)
        .putInt(data.size)
        .putInt(data.sumBytes())
        .putInt(header.getInt(0).inv())
    write(header.array())
    write(data)
    flush()
}

internal fun DataInputStream.receive(trace: AdbTrace? = null): Frame {
    val raw = ByteArray(24).also(::readFully)
    val head = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
    val command = head.int
    val a = head.int
    val b = head.int
    val size = head.int
    val checksum = head.int
    val type = String(raw, 0, 4, Charsets.US_ASCII)
    checkFrame(head.int == command.inv(), "BAD_MAGIC")
    if (type in setOf("CNXN", "AUTH", "STLS", "OPEN", "OKAY", "WRTE", "CLSE", "SYNC")) {
        trace?.event("RX $type a=$a b=$b len=$size")
    } else trace?.event("RX unknown frame")
    checkFrame(size in 0..4096, "BAD_LENGTH max=4096")
    val data = ByteArray(size).also(::readFully)
    checkFrame(
        data.sumBytes() == checksum,
        if (checksum == 0) "CHECKSUM_ZERO" else "CHECKSUM_MISMATCH",
    )
    return Frame(type, a, b, data)
}

fun interface Shell {
    fun run(command: String): String
}

class Adb(private val socket: Socket) : Shell, Closeable {
    internal val trace = AdbTrace()

    private fun send(type: String, a: Int, b: Int, data: ByteArray = byteArrayOf()) {
        trace.event("TX $type a=$a b=$b len=${data.size}")
        out.frame(type, a, b, data)
    }

    private val input by lazy { DataInputStream(socket.getInputStream().buffered()) }
    private val out by lazy { socket.getOutputStream().buffered() }
    private var stream = 0
    private var lastClosedPeer = 0

    override fun close() = socket.close()

    fun connect(address: InetSocketAddress, key: KeyPair, waiting: () -> Unit) {
        trace.event("TCP connect port=${address.port}")
        socket.connect(address, 3500)
        trace.event("TCP connected")
        socket.tcpNoDelay = true
        socket.soTimeout = 7000
        send("CNXN", 0x1000000, 4096, "host::\u0000".toByteArray())
        var attempts = 0
        while (true) {
            val packet =
                try {
                    input.receive(trace)
                } catch (e: EOFException) {
                    if (attempts == 2) throw Rejected() else throw e
                }
            when (packet.type) {
                "CNXN" -> {
                    trace.event("ADB connected authRounds=$attempts")
                    socket.soTimeout = 8000
                    return
                }
                "AUTH" -> {
                    checkFrame(
                        packet.a == 1 && packet.bytes.size == 20,
                        "BAD_AUTH expected=token/20",
                    )
                    when (attempts++) {
                        0 -> send("AUTH", 2, 0, signToken(key.private, packet.bytes))
                        1 -> {
                            trace.event("Awaiting TV approval")
                            waiting()
                            socket.soTimeout = 75000
                            send("AUTH", 3, 0, publicBlob(key.public as RSAPublicKey))
                        }
                        else -> throw Rejected()
                    }
                }
                else -> throw ProtocolError("HANDSHAKE expected=AUTH/CNXN")
            }
        }
    }

    // Serialize shell streams. Only application-defined commands reach this layer.
    @Synchronized
    override fun run(command: String): String {
        val request = "shell:$command\u0000".toByteArray()
        require(request.size <= 4096)
        val id = ++stream
        trace.event("stream=$id op=${trace.operation(command)}")
        send("OPEN", id, 0, request)
        val result = ByteArrayOutputStream()
        var peer = 0
        val start = System.nanoTime()
        while (true) {
            if (System.nanoTime() - start > 15_000_000_000L) throw SocketTimeoutException()
            val p = input.receive(trace)
            // adbd can close after its last WRTE, before our OKAY reaches it. In that
            // case it replies to the late OKAY with another CLSE for the retired stream.
            if (
                p.type == "CLSE" &&
                    p.bytes.isEmpty() &&
                    lastClosedPeer != 0 &&
                    p.b == id - 1 &&
                    p.a == lastClosedPeer
            ) {
                trace.event("Ignored duplicate CLSE")
                lastClosedPeer = 0
                continue
            }
            checkFrame(p.b == id, "WRONG_STREAM expectedB=$id peer=$peer lastPeer=$lastClosedPeer")
            checkFrame(peer == 0 || p.a == peer, "WRONG_PEER expectedA=$peer stream=$id")
            when (p.type) {
                "OKAY" -> {
                    checkFrame(peer == 0 && p.a != 0, "BAD_OKAY peer=$peer")
                    peer = p.a
                }
                "WRTE" -> {
                    checkFrame(peer != 0, "WRITE_BEFORE_OKAY")
                    checkFrame(result.size() + p.bytes.size <= 262144, "OUTPUT_LIMIT")
                    result.write(p.bytes)
                    send("OKAY", id, peer)
                }
                "CLSE" -> {
                    checkFrame(peer != 0, "OPEN_REFUSED closeBeforeOkay")
                    lastClosedPeer = peer
                    send("CLSE", id, peer)
                    return result.toString("UTF-8").trim()
                }
                else -> throw ProtocolError("SHELL expected=OKAY/WRTE/CLSE")
            }
        }
    }
}
