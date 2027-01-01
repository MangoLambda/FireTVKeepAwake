package ca.awake

import android.app.*
import android.content.Intent
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.*

class Pulse : Service() {
    companion object {
        val status = mutableStateOf(0)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var worker: Job? = null
    @Volatile private var current: Adb? = null

    override fun onBind(intent: Intent?) = null

    private fun notice(text: Int): Notification {
        val stop =
            PendingIntent.getService(
                this,
                1,
                Intent(this, Pulse::class.java).setAction("stop"),
                PendingIntent.FLAG_IMMUTABLE,
            )
        return Notification.Builder(this, "silk")
            .setSmallIcon(R.drawable.sun)
            .setContentTitle(getString(R.string.pulse))
            .setContentText(getString(text))
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.stop), stop).build())
            .build()
    }

    override fun onStartCommand(intent: Intent, flags: Int, startId: Int): Int {
        if (intent.action == "stop") {
            stopSelf()
            return START_NOT_STICKY
        }
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                "silk",
                getString(R.string.pulse),
                NotificationManager.IMPORTANCE_LOW,
            )
        )
        startForeground(42, notice(R.string.connecting))
        val d =
            Device(
                intent.getStringExtra("ip")!!,
                intent.getIntExtra("port", 5555),
                id = intent.getStringExtra("id")!!,
            )
        val recoverPackage = intent.getStringExtra("recoverPackage").orEmpty()
        val store = Store(this)
        val handle = intent.getLongExtra("net", 0)
        val interval = intent.getIntExtra("minutes", 5).coerceIn(1, 30) * 60000L
        worker?.cancel()
        status.value = R.string.connecting
        worker =
            scope.launch {
                var failures = 0
                while (isActive) {
                    val result =
                        try {
                            val lan = lan()
                            if (lan.network.networkHandle != handle) break
                            Adb(lan.network.socketFactory.createSocket()).use { adb ->
                                current = adb
                                // A background reconnect must never request fresh authorization.
                                adb.connect(lan.target(d), Keys.load()) { throw Rejected() }
                                val tv = Television(adb, store)
                                if (tv.identity() != d.id)
                                    throw IdentityError()
                                ensureActive()
                                val page = store.get("${d.id}.url").takeIf(::validUrl).orEmpty()
                                val result = tv.checkDisplay(recoverPackage, page) { ensureActive() }
                                failures = 0
                                result
                            }
                        } catch (_: SilkError) {
                            failures++
                            R.string.silkerror
                        } catch (_: IdentityError) {
                            break
                        } catch (_: Rejected) {
                            break
                        } catch (_: Exception) {
                            failures++
                            R.string.retrying
                        }
                    ensureActive()
                    if (failures >= 3) break
                    status.value = result
                    manager.notify(42, notice(result))
                    delay(if (result == R.string.retrying) 20000L else interval)
                }
                stopSelf(startId)
            }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        current?.close()
        status.value = 0
        super.onDestroy()
    }
}
