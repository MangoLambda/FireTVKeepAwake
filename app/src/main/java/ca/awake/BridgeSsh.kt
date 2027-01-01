package ca.awake

import com.jcraft.jsch.*
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.net.Socket
import java.net.SocketException
import kotlinx.coroutines.*
import java.security.KeyPair
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.util.Base64

// OpenSSH strings and positive mpints both use a four-byte length prefix.
private fun fields(vararg values: ByteArray): ByteArray {
    val bytes = ByteArrayOutputStream()
    DataOutputStream(bytes).use { out ->
        values.forEach {
            out.writeInt(it.size)
            out.write(it)
        }
    }
    return bytes.toByteArray()
}

internal class BridgeIdentity(private val pair: KeyPair) : Identity {
    override fun getAlgName() = "ssh-rsa"
    override fun getName() = "tdg-adb-bridge"
    override fun clear() {}
    override fun isEncrypted() = false
    override fun setPassphrase(passphrase: ByteArray?) = false

    override fun getPublicKeyBlob(): ByteArray {
        val key = pair.public as RSAPublicKey
        return fields(algName.toByteArray(), key.publicExponent.toByteArray(), key.modulus.toByteArray())
    }

    fun publicLine() = "$algName ${Base64.getEncoder().encodeToString(publicKeyBlob)}"

    override fun getSignature(data: ByteArray) = getSignature(data, "rsa-sha2-256")

    override fun getSignature(data: ByteArray, algorithm: String): ByteArray {
        require(algorithm == "rsa-sha2-256")
        val signature = Signature.getInstance("SHA256withRSA")
        signature.initSign(pair.private)
        signature.update(data)
        return fields(algorithm.toByteArray(), signature.sign())
    }
}

internal fun bridgeSession(identity: BridgeIdentity): Session {
    val host = "patrouilleorford.ca"
    val pin = "$host ecdsa-sha2-nistp256 AAAAE2VjZHNhLXNoYTItbmlzdHAyNTYAAAAIbmlzdHAyNTYAAABBBKaZLSXkD2V9swJE5Z9ax1kK18RyE6KjQYrzrvmwM98RCsEsrX1RbJdd2MTZq873bJqriHdCKLbpgfTw1JGbpi4="
    val ssh = JSch()
    ssh.setKnownHosts(pin.byteInputStream())
    ssh.addIdentity(identity, null)
    return ssh.getSession("deploy", host).apply {
        setConfig("StrictHostKeyChecking", "yes")
        setConfig("server_host_key", "ecdsa-sha2-nistp256")
        setConfig("PreferredAuthentications", "publickey")
        setConfig("PubkeyAcceptedAlgorithms", "rsa-sha2-256")
        setConfig("kex", "ecdh-sha2-nistp256")
        setServerAliveInterval(15000)
        setServerAliveCountMax(3)
    }
}

internal suspend fun forwardAdb(ssh: Session, ready: () -> Unit, connect: suspend () -> Socket) {
    val channel = ssh.openChannel("exec") as ChannelExec
    channel.setCommand("tdg-adb-listen")
    val input = channel.inputStream
    val output = channel.outputStream
    channel.connect(10000)
    check(input.read() == 'R'.code)
    ready()
    check(input.read() == 'C'.code)
    connect().use { socket ->
        coroutineScope {
            launch(Dispatchers.IO) {
                try {
                    val source = socket.getInputStream()
                    val buffer = ByteArray(32768)
                    while (isActive) {
                        val length = source.read(buffer)
                        if (length < 0) break
                        output.write(buffer, 0, length)
                        // JSch buffers writes. Even a single small ADB reply must go out now.
                        output.flush()
                    }
                } catch (e: SocketException) {
                    if (!socket.isClosed) throw e
                } finally {
                    channel.disconnect()
                }
            }
            try {
                input.copyTo(socket.getOutputStream(), 32768)
            } finally {
                socket.close()
            }
        }
    }
}
