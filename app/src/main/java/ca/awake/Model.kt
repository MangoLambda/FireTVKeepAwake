package ca.awake

import android.app.Application
import android.content.Intent
import androidx.compose.runtime.*
import androidx.lifecycle.*
import java.net.*
import java.security.GeneralSecurityException
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.*

fun date(time: Long) =
    if (time == 0L) "—"
    else DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(time))

fun errorMessage(e: Exception) =
    when (e) {
        is SocketTimeoutException -> R.string.timeout
        is ConnectException -> R.string.refused
        is NoLan,
        is SecurityException -> R.string.network
        is OffLan -> R.string.offlan
        is Rejected -> R.string.rejected
        is IdentityError -> R.string.wrong
        is StalePreview -> R.string.changed
        is BackupError -> R.string.disk
        is GeneralSecurityException -> R.string.keys
        is ProtocolError -> R.string.protocol
        is SilkError -> R.string.silkerror
        else -> R.string.lost
    }

class Model(val app: Application) : AndroidViewModel(app) {
    val store = Store(app)
    var saved by mutableStateOf(store.saved())
    var found by mutableStateOf(listOf<Device>())
    var searching by mutableStateOf(false)
    var stage by mutableIntStateOf(0)
    var message by mutableIntStateOf(0)
    var device by mutableStateOf(Device(""))
    var info by mutableStateOf<Info?>(null)
    var values by mutableStateOf(mapOf<Option, String>())
    var original by mutableStateOf(mapOf<Option, String>())
    var results by mutableStateOf(mapOf<Option, Boolean>())
    var failureTrace by mutableStateOf("")
        private set

    var logs by mutableStateOf(listOf<String>())
    var url by mutableStateOf("")
    var auto by mutableStateOf(false)
    var rememberUrl by mutableStateOf(false)
    private var scan: Job? = null
    private var work: Job? = null
    @Volatile private var client: Adb? = null
    private var tv: Television? = null
    private var network: Lan? = null

    init {
        search(false)
    }

    fun stopSearch() {
        scan?.cancel()
        searching = false
    }

    fun search(active: Boolean) {
        stopSearch()
        searching = true
        message = 0
        found = emptyList()
        scan =
            viewModelScope.launch {
                val scope = this
                try {
                    app.discover(active) { d ->
                        scope.launch(Dispatchers.Main) { found = merge(found, d) }
                    }
                } catch (e: Exception) {
                    if (isActive) message = errorMessage(e)
                } finally {
                    if (isActive) searching = false
                }
            }
    }

    fun forget(d: Device) {
        store.forget(d.id)
        saved = store.saved()
    }

    fun rename(name: String) {
        device = device.copy(name = name.trim().take(60))
        store.remember(device)
        saved = store.saved()
    }

    fun persistUrl() {
        val id = device.id
        store.put("$id.url", if (rememberUrl) url else "")
        store.put("$id.auto", (auto && rememberUrl).toString())
        if (!rememberUrl) store.put("$id.last", "")
    }

    private fun log(line: String) {
        val stamp = DateFormat.getTimeInstance().format(Date())
        logs = (logs + "$stamp  $line").takeLast(100)
    }

    fun startBridge() {
        val net = network ?: return
        if (info?.id != device.id) return
        app.startForegroundService(
            Intent(app, Bridge::class.java)
                .putExtra("ip", device.ip)
                .putExtra("port", device.port)
                .putExtra("id", device.id)
                .putExtra("net", net.network.networkHandle)
        )
    }

    fun stopBridge() {
        app.stopService(Intent(app, Bridge::class.java))
    }

    private fun close() {
        stopBridge()
        runCatching { client?.close() }
        client = null
        tv = null
        info = null
        stage = 0
    }

    fun disconnect() {
        work?.cancel()
        close()
        stopPulse()
        message = R.string.disconnected
    }

    override fun onCleared() {
        stopBridge()
        client?.close()
    }

    private fun task(status: Int, action: suspend () -> Unit) {
        if (stage != 0) return
        message = 0
        stage = status
        work =
            viewModelScope.launch {
                try {
                    action()
                } catch (e: Exception) {
                    if (!isActive) return@launch
                    client?.let {
                        failureTrace = it.trace.failure(e, android.os.Build.VERSION.SDK_INT)
                    }
                    log(e.javaClass.simpleName)
                    message = errorMessage(e)
                    if (e !is SilkError && e !is BackupError && e !is StalePreview) close()
                } finally {
                    if (isActive) stage = 0
                }
            }
    }

    fun reset() =
        task(R.string.working) {
            stopPulse()
            withContext(Dispatchers.IO) { Keys.reset() }
            message = R.string.resetdone
        }

    fun connect(d: Device) =
        task(R.string.connecting) {
            stopSearch()
            device = d
            failureTrace = ""
            logs = emptyList()
            results = emptyMap()
            val lan = app.lan()
            val address = lan.target(d)
            network = lan
            val adb = Adb(lan.network.socketFactory.createSocket())
            client = adb
            val session = Television(adb, store, ::log)
            withContext(Dispatchers.IO) {
                adb.connect(address, Keys.load()) { if (client === adb) stage = R.string.waiting }
            }
            stage = R.string.reading
            val data = withContext(Dispatchers.IO) { session.info() }
            if (d.id.isNotBlank() && data.id != d.id) throw IdentityError()
            val previous = saved.firstOrNull { it.id == data.id }
            device =
                d.copy(
                    id = data.id,
                    name = previous?.name ?: data.name.ifBlank { data.model.ifBlank { d.ip } },
                )
            tv = session
            refreshState(session)
            store.remember(device)
            saved = store.saved()
            url = store.get("${data.id}.url")
            rememberUrl = url.isNotEmpty()
            auto = store.get("${data.id}.auto").toBoolean()
            info = data
            log("ADB → OK")
        }

    private suspend fun refreshState(session: Television) {
        values = withContext(Dispatchers.IO) { session.readAll() }
        original = store.originals(device.id)
    }

    fun refresh() =
        task(R.string.reading) {
            refreshState(tv!!)
            results = emptyMap()
        }

    fun apply(extra: Set<Option>, restore: Boolean) =
        task(if (restore) R.string.restoring else R.string.applying) {
            val session = tv!!
            val id = device.id
            results = withContext(Dispatchers.IO) { session.configure(id, extra, restore, values) }
            stage = R.string.verifying
            refreshState(session)
            if (results.values.any { !it }) message = R.string.partial
            else if (restore) message = R.string.restored
            else {
                store.mark("$id.configured")
                message = R.string.success
                if (auto && rememberUrl && validUrl(url)) launchBrowser(url)
            }
        }

    private suspend fun launchBrowser(value: String) {
        val pkg = info!!.silk
        val session = tv!!
        withContext(Dispatchers.IO) { session.open(pkg, value) }
        if (value.isNotEmpty()) {
            persistUrl()
            if (rememberUrl) store.put("${device.id}.last", value)
        }
    }

    fun open(value: String) =
        task(R.string.working) {
            launchBrowser(value)
            message = R.string.opened
        }

    fun pulse(minutes: Int, recover: Boolean) {
        val net = network ?: return
        app.startForegroundService(
            Intent(app, Pulse::class.java)
                .putExtra("ip", device.ip)
                .putExtra("port", device.port)
                .putExtra("id", device.id)
                .putExtra("net", net.network.networkHandle)
                .putExtra("minutes", minutes)
                .putExtra("recoverPackage", if (recover) info?.silk else null)
        )
    }

    fun stopPulse() {
        app.stopService(Intent(app, Pulse::class.java))
    }

    fun report(): String = buildString {
        val data = info
        if (data != null) {
            appendLine(
                "${data.maker} ${data.model} • Android ${data.android} • Fire OS ${data.fire} • ${data.build}"
            )
            appendLine(data.silk)
            for (o in Option.entries) appendLine("${o.key}  ${original[o] ?: "—"} → ${values[o]}")
        }
        logs.forEach { appendLine(it) }
        if (failureTrace.isNotEmpty()) append(failureTrace)
    }
}
