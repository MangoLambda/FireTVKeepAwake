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

class ProtocolError : IOException()

private fun checkFrame(ok: Boolean) {
    if (!ok) throw ProtocolError()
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

internal fun DataInputStream.receive(): Frame {
    val raw = ByteArray(24).also(::readFully)
    val head = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
    val command = head.int
    val a = head.int
    val b = head.int
    val size = head.int
    val checksum = head.int
    checkFrame(size in 0..4096 && head.int == command.inv())
    val data = ByteArray(size).also(::readFully)
    checkFrame(data.sumBytes() == checksum)
    return Frame(String(raw, 0, 4, Charsets.US_ASCII), a, b, data)
}

fun interface Shell {
    fun run(command: String): String
}

class Adb(private val socket: Socket) : Shell, Closeable {
    private val input by lazy { DataInputStream(socket.getInputStream().buffered()) }
    private val out by lazy { socket.getOutputStream().buffered() }
    private var stream = 0
    private var lastClosedPeer = 0

    override fun close() = socket.close()

    fun connect(address: InetSocketAddress, key: KeyPair, waiting: () -> Unit) {
        socket.connect(address, 3500)
        socket.tcpNoDelay = true
        socket.soTimeout = 7000
        out.frame("CNXN", 0x1000000, 4096, "host::\u0000".toByteArray())
        var attempts = 0
        while (true) {
            val packet =
                try {
                    input.receive()
                } catch (e: EOFException) {
                    if (attempts == 2) throw Rejected() else throw e
                }
            when (packet.type) {
                "CNXN" -> {
                    socket.soTimeout = 8000
                    return
                }
                "AUTH" -> {
                    checkFrame(packet.a == 1 && packet.bytes.size == 20)
                    when (attempts++) {
                        0 -> out.frame("AUTH", 2, 0, signToken(key.private, packet.bytes))
                        1 -> {
                            waiting()
                            socket.soTimeout = 75000
                            out.frame("AUTH", 3, 0, publicBlob(key.public as RSAPublicKey))
                        }
                        else -> throw Rejected()
                    }
                }
                else -> throw ProtocolError()
            }
        }
    }

    // Serialize shell streams. Only application-defined commands reach this layer.
    @Synchronized
    override fun run(command: String): String {
        val request = "shell:$command\u0000".toByteArray()
        require(request.size <= 4096)
        val id = ++stream
        out.frame("OPEN", id, 0, request)
        val result = ByteArrayOutputStream()
        var peer = 0
        val start = System.nanoTime()
        while (true) {
            if (System.nanoTime() - start > 15_000_000_000L) throw SocketTimeoutException()
            val p = input.receive()
            // adbd can close after its last WRTE, before our OKAY reaches it. In that
            // case it replies to the late OKAY with another CLSE for the retired stream.
            if (
                p.type == "CLSE" &&
                    p.bytes.isEmpty() &&
                    lastClosedPeer != 0 &&
                    p.b == id - 1 &&
                    p.a == lastClosedPeer
            ) {
                lastClosedPeer = 0
                continue
            }
            checkFrame(p.b == id && (peer == 0 || p.a == peer))
            when (p.type) {
                "OKAY" -> {
                    checkFrame(peer == 0 && p.a != 0)
                    peer = p.a
                }
                "WRTE" -> {
                    checkFrame(peer != 0 && result.size() + p.bytes.size <= 262144)
                    result.write(p.bytes)
                    out.frame("OKAY", id, peer)
                }
                "CLSE" -> {
                    checkFrame(peer != 0)
                    lastClosedPeer = peer
                    out.frame("CLSE", id, peer)
                    return result.toString("UTF-8").trim()
                }
                else -> throw ProtocolError()
            }
        }
    }
}
