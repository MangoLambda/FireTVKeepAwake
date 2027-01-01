package ca.awake

import android.Manifest
import kotlinx.coroutines.*
import android.content.pm.PackageManager
import android.os.*
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.*
import androidx.lifecycle.viewmodel.compose.viewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val dark = isSystemInDarkTheme()
            val palette =
                when {
                    Build.VERSION.SDK_INT >= 31 ->
                        if (dark) dynamicDarkColorScheme(this) else dynamicLightColorScheme(this)
                    dark -> darkColorScheme(primary = Color(0xFF80DFCE))
                    else ->
                        lightColorScheme(
                            primary = Color(0xFF006B60),
                            background = Color(0xFFF3F6F8),
                        )
                }
            MaterialTheme(colorScheme = palette) { Home(viewModel()) }
        }
    }
}

@Composable
fun Heading(text: String) =
    Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

@Composable
fun Hint(text: String) =
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

@Composable
fun Action(label: Int, enabled: Boolean = true, click: () -> Unit) {
    Button(
        onClick = click,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
    ) {
        Text(stringResource(label))
    }
}

@Composable
fun Panel(body: @Composable ColumnScope.() -> Unit) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = body,
        )
    }
}

@Composable
fun Expand(label: Int, body: @Composable ColumnScope.() -> Unit) {
    var show by rememberSaveable { mutableStateOf(false) }
    Panel {
        Row(
            Modifier.fillMaxWidth().clickable { show = !show }.heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f)) { Heading(stringResource(label)) }
            Icon(if (show) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, null)
        }
        AnimatedVisibility(show) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), content = body)
        }
    }
}

@Composable
fun Confirm(title: Int, details: Int, close: () -> Unit, onYes: () -> Unit) {
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(title)) },
        text = { Text(stringResource(details)) },
        dismissButton = { TextButton(close) { Text(stringResource(R.string.cancel)) } },
        confirmButton = {
            Button({
                close()
                onYes()
            }) {
                Text(stringResource(R.string.ok))
            }
        },
    )
}

@Composable
fun Field(
    label: Int,
    value: String,
    type: KeyboardType = KeyboardType.Text,
    change: (String) -> Unit,
) {
    OutlinedTextField(
        value,
        change,
        Modifier.fillMaxWidth(),
        label = { Text(stringResource(label)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = type),
        shape = RoundedCornerShape(14.dp),
    )
}

@Composable
fun Toggle(title: Int, on: Boolean, enabled: Boolean = true, change: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled) { change(!on) }.heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(title), Modifier.weight(1f))
        Switch(on, change, enabled = enabled)
    }
}

@Composable
fun Home(m: Model) {
    val info = m.info
    val scroll = rememberScrollState()
    LaunchedEffect(info, m.message, m.stage) {
        if (m.message != 0 || info != null || m.stage != 0) scroll.scrollTo(0)
    }
    BackHandler(info != null || m.stage != 0) { m.disconnect() }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.safeDrawingPadding()
                .imePadding()
                .verticalScroll(scroll)
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Image(
                    painterResource(R.drawable.sun),
                    null,
                    Modifier.size(48.dp)
                        .clip(RoundedCornerShape(15.dp))
                        .background(Color(0xFF102641)),
                )
                Heading("Fire TV Keep Awake")
            }
            if (m.stage != 0) {
                Panel {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Heading(stringResource(m.stage))
                    Hint(m.device.endpoint)
                    if (m.stage == R.string.waiting) Text(stringResource(R.string.authorize))
                    TextButton(m::disconnect) { Text(stringResource(R.string.cancel)) }
                }
                if (info == null) Expand(R.string.help) { Hint(stringResource(R.string.tips)) }
            } else {
                if (m.message != 0)
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                    ) {
                        Text(stringResource(m.message), Modifier.fillMaxWidth().padding(16.dp))
                    }
                if (m.failureTrace.isNotEmpty()) FailureTrace(m.failureTrace)
                if (info == null) Picker(m) else key(info.id) { Dashboard(m, info) }
                if (m.logs.isNotEmpty() || info != null) Diagnostics(m)
                if (info != null)
                    TextButton(m::disconnect) { Text(stringResource(R.string.disconnect)) }
            }
        }
    }
}

@Composable
fun DeviceRow(m: Model, d: Device) {
    var forget by remember { mutableStateOf(false) }
    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(
            Modifier.fillMaxWidth().clickable { m.connect(d) }.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Default.PlayArrow, null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Heading(d.name.ifBlank { stringResource(R.string.unknown) })
                Hint(d.endpoint)
                if (d.id.isEmpty())
                    Hint(stringResource(if (d.open) R.string.portopen else R.string.check))
            }
            if (d.id.isNotEmpty())
                IconButton({ forget = true }) {
                    Icon(Icons.Default.Delete, stringResource(R.string.forget))
                }
        }
    }
    if (forget) Confirm(R.string.forget, R.string.forgetinfo, { forget = false }) { m.forget(d) }
}

@Composable
fun Picker(m: Model) {
    var scan by remember { mutableStateOf(false) }
    var reset by remember { mutableStateOf(false) }
    var manual by rememberSaveable { mutableStateOf(false) }
    var ip by rememberSaveable { mutableStateOf("") }
    var port by rememberSaveable { mutableStateOf("5555") }
    var advanced by rememberSaveable { mutableStateOf(false) }
    Text(
        stringResource(R.string.select),
        style = MaterialTheme.typography.headlineLarge,
        fontWeight = FontWeight.Bold,
    )
    Hint(stringResource(R.string.trusted))
    if (m.device.ip.isNotBlank() && m.info == null && m.message != 0) {
        OutlinedButton({ m.connect(m.device) }) {
            Text(stringResource(R.string.retry) + " · " + m.device.ip)
        }
    }
    if (m.saved.isNotEmpty()) {
        Heading(stringResource(R.string.saved))
        m.saved.forEach { key(it.id) { DeviceRow(m, it) } }
    }
    val visible = m.found.filter { d -> m.saved.none { it.endpoint == d.endpoint } }
    if (m.searching) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.searching), Modifier.weight(1f))
            TextButton(m::stopSearch) { Text(stringResource(R.string.stop)) }
        }
    } else if (visible.isEmpty() && m.saved.isEmpty()) {
        Surface(color = Color(0xFF102641), shape = RoundedCornerShape(26.dp)) {
            Column(
                Modifier.fillMaxWidth().padding(22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Image(painterResource(R.drawable.sun), null, Modifier.size(92.dp))
                Text(
                    stringResource(R.string.empty),
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                )
                Spacer(Modifier.height(14.dp))
                FilledTonalButton({ m.search(false) }) { Text(stringResource(R.string.again)) }
            }
        }
    }
    if (visible.isNotEmpty()) {
        Heading(stringResource(R.string.near))
        visible.forEach { key(it.endpoint) { DeviceRow(m, it) } }
    }
    if (!m.searching && (m.saved.isNotEmpty() || visible.isNotEmpty()))
        TextButton({ m.search(false) }) { Text(stringResource(R.string.again)) }
    OutlinedButton({ scan = true }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Text(stringResource(R.string.scan))
    }
    TextButton({ manual = !manual }, Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.manual))
    }
    if (manual)
        Panel {
            Field(R.string.ip, ip, KeyboardType.Decimal) { ip = it.trim() }
            TextButton({ advanced = !advanced }) { Text(stringResource(R.string.advanced)) }
            if (advanced) Field(R.string.port, port, KeyboardType.Number) { port = it }
            val p = if (advanced) port.toIntOrNull() ?: 0 else 5555
            Action(R.string.connect, ipv4(ip) != null && p in 1..65535) { m.connect(Device(ip, p)) }
        }
    Expand(R.string.help) { Hint(stringResource(R.string.tips)) }
    TextButton({ reset = true }) { Text(stringResource(R.string.reset)) }
    if (scan) Confirm(R.string.scan, R.string.scaninfo, { scan = false }) { m.search(true) }
    if (reset) Confirm(R.string.reset, R.string.resetinfo, { reset = false }, m::reset)
}

val Option.title
    get() =
        when (this) {
            Option.Sleep -> R.string.sleep
            Option.Screen -> R.string.screen
            Option.Saver -> R.string.saver
            Option.Ambient -> R.string.ambient
        }

@Composable
fun display(o: Option, v: String): String =
    when {
        v == ABSENT -> stringResource(if (o.optional) R.string.unsupported else R.string.absent)
        !v.number() -> stringResource(R.string.unreadable)
        o.optional && v == "1" -> stringResource(R.string.enabled)
        o.optional && v != "0" -> stringResource(R.string.unsupported)
        v == "0" || v == "-1" -> stringResource(R.string.disabled)
        v == Option.Screen.target -> stringResource(R.string.days)
        v.toLong() >= 60000 -> "${v.toLong()/60000} min"
        else -> "$v ms"
    }

@Composable
fun Dashboard(m: Model, data: Info) {
    val enabled = enabledIdleFeatures(m.values)
    var extra by rememberSaveable(data.id, enabled) { mutableStateOf(enabled) }
    var review by remember { mutableStateOf(false) }
    var restore by remember { mutableStateOf(false) }
    val configured = Option.entries.filterNot { it.optional }.all { m.values[it] == it.target }
    Surface(
        shape = RoundedCornerShape(26.dp),
        color = Color(0xFF102641),
        contentColor = Color.White,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                "●  " + stringResource(R.string.connected) + "  ·  " + m.device.ip,
                color = Color(0xFF90E9D6),
            )
            Text(
                m.device.name,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
            Text("${data.maker} ${data.model}", color = Color(0xFFCFD9E9))
            HorizontalDivider(color = Color(0xFF35506B))
            Heading(stringResource(if (configured) R.string.configured else R.string.ready))
            Text(stringResource(R.string.explain), style = MaterialTheme.typography.bodyMedium)
            Button(
                { review = true },
                Modifier.fillMaxWidth().heightIn(min = 52.dp),
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF90E9D6),
                        contentColor = Color(0xFF102641),
                    ),
            ) {
                Icon(Icons.Default.PlayArrow, null)
                Text(stringResource(R.string.awake), fontWeight = FontWeight.Bold)
            }
        }
    }
    BridgePanel(m)
    Panel {
        Heading(stringResource(R.string.settings))
        for ((o, v) in m.values) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(o.title), Modifier.weight(1f))
                Column(horizontalAlignment = Alignment.End, modifier = Modifier.weight(1f)) {
                    Hint(display(o, v))
                    m.results[o]?.let {
                        Text(
                            stringResource(if (it) R.string.verified else R.string.failed),
                            color =
                                if (it) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }
        }
        TextButton(m::refresh) { Text(stringResource(R.string.refresh)) }
        Heading(stringResource(R.string.optional))
        for (o in listOf(Option.Saver, Option.Ambient)) {
            Toggle(o.title, o in extra, m.values[o] == "1") {
                extra = if (it) extra + o else extra - o
            }
        }
        Hint(stringResource(R.string.optionalinfo))
    }
    Expand(R.string.silk) {
        if (data.silk.isEmpty()) Hint(stringResource(R.string.nosilk))
        else {
            OutlinedButton({ m.open("") }) { Text(stringResource(R.string.launch)) }
            Field(R.string.link, m.url, KeyboardType.Uri) { m.url = it.trim() }
            val valid = validUrl(m.url)
            if (m.url.isNotEmpty() && !valid) Hint(stringResource(R.string.invalid))
            Toggle(R.string.remember, m.rememberUrl, valid || m.rememberUrl) {
                m.rememberUrl = it
                if (!it) m.auto = false
                m.persistUrl()
            }
            Toggle(R.string.auto, m.auto, m.rememberUrl && valid) {
                m.auto = it
                m.persistUrl()
            }
            if (m.rememberUrl && valid)
                TextButton({
                    m.persistUrl()
                    m.message = R.string.saved_url
                }) {
                    Text(stringResource(R.string.save))
                }
            Action(R.string.open, valid) { m.open(m.url) }
            val last = m.store.get("${data.id}.last")
            if (validUrl(last))
                TextButton({
                    m.url = last
                    m.open(last)
                }) {
                    Text(stringResource(R.string.last))
                }
        }
    }
    Expand(R.string.pulse) { PulseControls(m) }
    Panel {
        OutlinedButton(
            { restore = true },
            Modifier.fillMaxWidth(),
            enabled = m.original.isNotEmpty(),
        ) {
            Text(stringResource(R.string.restore))
        }
        Hint(stringResource(R.string.warning))
    }
    if (review)
        AlertDialog(
            onDismissRequest = { review = false },
            title = { Heading(stringResource(R.string.review)) },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Heading(m.device.name + " · " + m.device.ip)
                    Hint(stringResource(R.string.notice))
                    for ((o, v) in m.values) if (!o.optional || o in extra) {
                        Heading(stringResource(o.title))
                        Text(
                            if (o.supports(v)) display(o, v) + " → " + display(o, o.target)
                            else display(o, v)
                        )
                        Hint(o.key + " = " + v)
                    }
                    if (m.auto && m.rememberUrl && validUrl(m.url))
                        Hint(stringResource(R.string.auto) + " · " + m.url)
                    Hint(stringResource(R.string.warning))
                }
            },
            dismissButton = {
                TextButton({ review = false }) { Text(stringResource(R.string.cancel)) }
            },
            confirmButton = {
                Button({
                    review = false
                    m.apply(extra.toSet(), false)
                }) {
                    Text(stringResource(R.string.ok))
                }
            },
        )
    if (restore)
        Confirm(R.string.restore, R.string.restoreinfo, { restore = false }) {
            m.apply(emptySet(), true)
        }
    Expand(R.string.advanced) {
        var name by remember { mutableStateOf(m.device.name) }
        Field(R.string.name, name) { name = it }
        Action(R.string.save, name.isNotBlank()) { m.rename(name) }
    }
}

@Composable
fun PulseControls(m: Model) {
    var minutes by rememberSaveable { mutableIntStateOf(1) }
    var recover by rememberSaveable(m.device.id) { mutableStateOf(true) }
    val permission =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            if (it) m.pulse(minutes, recover) else m.message = R.string.notify
        }
    Hint(stringResource(R.string.experiment))
    val status = Pulse.status.value
    if (status != 0) {
        Heading(stringResource(status))
        Action(R.string.stop, click = m::stopPulse)
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (n in listOf(1, 5, 10)) FilterChip(
                minutes == n,
                { minutes = n },
                { Text("$n min") },
            )
        }
        if (!m.info?.silk.isNullOrEmpty()) {
            Toggle(R.string.recover, recover) { recover = it }
            if (recover) Hint(stringResource(R.string.recover_hint))
        }
        Action(R.string.start) {
            if (
                Build.VERSION.SDK_INT >= 33 &&
                    m.app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                        PackageManager.PERMISSION_GRANTED
            )
                permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            else m.pulse(minutes, recover)
        }
    }
}

@Composable
private fun FailureTrace(trace: String) {
    val clipboard = LocalClipboardManager.current
    var copied by remember(trace) { mutableStateOf(false) }
    var expanded by remember(trace) { mutableStateOf(false) }
    Panel {
        Text(
            if (expanded) trace else trace.trimEnd().lines().takeLast(2).joinToString("\n"),
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
        )
        Action(if (copied) R.string.copied else R.string.copy_trace) {
            clipboard.setText(AnnotatedString(trace))
            copied = true
        }
        TextButton({ expanded = !expanded }) {
            Text(stringResource(if (expanded) R.string.hide_trace else R.string.view_trace))
        }
    }
}

@Composable
fun Diagnostics(m: Model) {
    val clip = LocalClipboardManager.current
    Expand(R.string.diag) {
        val id = m.device.id
        if (m.info != null) {
            for ((label, key) in
                listOf(
                    R.string.seen to "seen",
                    R.string.backup to "backup",
                    R.string.config to "configured",
                )) Hint(stringResource(label) + " · " + date(m.store.timestamp("$id.$key")))
            Heading(stringResource(R.string.raw))
        }
        val report = m.report()
        Text(report, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
        OutlinedButton({
            clip.setText(AnnotatedString(report))
            m.message = R.string.copied
        }) {
            Text(stringResource(R.string.copy))
        }
    }
}

@Composable
private fun BridgePanel(m: Model) {
    val status = Bridge.status.intValue
    val error = Bridge.error.intValue
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) m.startBridge() else Bridge.error.intValue = R.string.bridge_permission
    }
    if (status != 0) {
        Panel {
            Heading(stringResource(R.string.bridge))
            Hint(m.device.endpoint)
            Text(stringResource(status))
            Action(R.string.bridge_stop, click = m::stopBridge)
        }
        return
    }
    Expand(R.string.bridge) {
        Hint(stringResource(R.string.bridge_warning, m.device.endpoint))
        val clipboard = LocalClipboardManager.current
        val scope = rememberCoroutineScope()
        var copied by remember { mutableStateOf(false) }
        TextButton({
            scope.launch {
                val key = withContext(Dispatchers.IO) {
                    runCatching { BridgeKey.load().publicLine() }.getOrNull()
                }
                if (key == null) Bridge.error.intValue = R.string.keys
                else {
                    clipboard.setText(AnnotatedString(key))
                    copied = true
                }
            }
        }) { Text(stringResource(if (copied) R.string.bridge_copied else R.string.bridge_copy)) }
        Action(R.string.bridge_start) {
            if (Build.VERSION.SDK_INT >= 33 &&
                m.app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            else m.startBridge()
        }
    }
    if (error != 0) Text(stringResource(error), color = MaterialTheme.colorScheme.error)
}
