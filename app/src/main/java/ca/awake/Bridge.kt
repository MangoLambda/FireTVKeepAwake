package ca.awake

import android.app.*
import android.content.Intent
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.compose.runtime.mutableIntStateOf
import com.jcraft.jsch.Session
import java.net.Socket
import java.security.*
import kotlinx.coroutines.*

internal object BridgeKey {
    private const val alias = "tdg-ssh"

    @Synchronized
    fun load(): BridgeIdentity {
        val db = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (db.containsAlias(alias))
            return BridgeIdentity(KeyPair(db.getCertificate(alias).publicKey, db.getKey(alias, null) as PrivateKey))
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
            .setKeySize(2048)
            .setDigests(KeyProperties.DIGEST_SHA256)
            .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1)
            .build()
        return BridgeIdentity(KeyPairGenerator.getInstance("RSA", "AndroidKeyStore")
            .apply { initialize(spec) }.generateKeyPair())
    }
}

class Bridge : Service() {
    companion object {
        val status = mutableIntStateOf(0)
        val error = mutableIntStateOf(0)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var session: Session? = null
    @Volatile private var target: Socket? = null

    override fun onBind(intent: Intent?) = null

    @Synchronized
    private fun show(label: Int) {
        if (!scope.isActive) return
        val starting = status.intValue == 0
        status.intValue = label
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel("adb", getString(R.string.bridge), NotificationManager.IMPORTANCE_LOW)
        )
        val stop = PendingIntent.getService(this, 0, Intent(this, Bridge::class.java).setAction("stop"),
            PendingIntent.FLAG_IMMUTABLE)
        val notice = Notification.Builder(this, "adb")
            .setSmallIcon(R.drawable.sun)
            .setContentTitle(getString(R.string.bridge))
            .setContentText(getString(label))
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.stop), stop).build())
            .setOnlyAlertOnce(true)
            .build()
        if (starting) startForeground(43, notice) else manager.notify(43, notice)
    }

    override fun onStartCommand(intent: Intent, flags: Int, startId: Int): Int {
        if (intent.action == "stop") {
            stopSelf()
            return START_NOT_STICKY
        }
        if (status.intValue != 0) return START_NOT_STICKY
        error.intValue = 0
        show(R.string.connecting)
        val device = Device(intent.getStringExtra("ip").orEmpty(), intent.getIntExtra("port", 0),
            id = intent.getStringExtra("id").orEmpty())
        val handle = intent.getLongExtra("net", 0)
        scope.launch {
            try {
                val local = lan()
                require(local.network.networkHandle == handle && device.id.isNotEmpty())
                local.target(device)
                launch {
                    while (isActive) {
                        delay(1500)
                        if (runCatching { lan().network }.getOrNull() != local.network) {
                            error.intValue = R.string.network
                            stopSelf()
                            break
                        }
                    }
                }
                val identity = BridgeKey.load()
                while (isActive) {
                    show(R.string.connecting)
                    val ssh = bridgeSession(identity)
                    session = ssh
                    try {
                        ensureActive()
                        ssh.connect(12000)
                        relay(ssh, local, device)
                    } finally {
                        ssh.disconnect()
                    }
                    delay(1000)
                }
            } catch (e: Exception) {
                if (isActive) error.intValue = when (e) {
                    is IdentityError, is Rejected, is OffLan, is NoLan -> errorMessage(e)
                    else -> R.string.bridge_failed
                }
            } finally {
                if (isActive) stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private suspend fun relay(ssh: Session, local: Lan, device: Device) {
        forwardAdb(ssh, { show(R.string.bridge_ready) }) {
            currentCoroutineContext().ensureActive()
            val address = local.target(device)
            // Recheck identity after an arbitrarily long wait for adb connect.
            Adb(local.network.socketFactory.createSocket()).use { adb ->
                adb.connect(address, Keys.load()) { throw Rejected() }
                if (Television(adb, Store(this)).identity() != device.id) throw IdentityError()
            }
            val socket = local.network.socketFactory.createSocket()
            target = socket
            try {
                currentCoroutineContext().ensureActive()
                socket.connect(address, 5000)
                show(R.string.bridge_active)
                socket
            } catch (e: Exception) {
                socket.close()
                throw e
            }
        }
    }

    @Synchronized
    override fun onDestroy() {
        scope.cancel()
        target?.close()
        // JSch can write SSH close packets. Keep that work off the main thread.
        session?.let { ssh -> CoroutineScope(Dispatchers.IO).launch { ssh.disconnect() } }
        status.intValue = 0
        super.onDestroy()
    }
}
