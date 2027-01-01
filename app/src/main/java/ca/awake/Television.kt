package ca.awake

import java.net.URI
import java.security.MessageDigest

enum class Option(val table: String, val key: String, val target: String) {
    Sleep("secure", "sleep_timeout", "0"),
    Screen("system", "screen_off_timeout", "2147460000"),
    Saver("secure", "screensaver_enabled", "0"),
    Ambient("secure", "amazon_ambient_enabled", "0");

    val optional
        get() = this == Saver || this == Ambient

    val path
        get() = "$table $key"
}

const val ABSENT = "null"
const val ERROR = "?"

fun String.number() = matches(Regex("-?[0-9]{1,18}"))

fun Option.supports(value: String) =
    if (optional) value == "0" || value == "1" else value.number() || value == ABSENT

fun enabledIdleFeatures(values: Map<Option, String>) =
    Option.entries.filter { it.optional && values[it] == "1" }

interface Journal {
    fun originals(id: String): Map<Option, String>

    fun save(id: String, values: Map<Option, String>)
}

class IdentityError : Exception()

class StalePreview : Exception()

class BackupError : Exception()

class SilkError : Exception()

fun validUrl(url: String) =
    runCatching {
            val uri = URI(url)
            uri.scheme?.lowercase() in listOf("https", "http") &&
                !uri.host.isNullOrEmpty() &&
                uri.rawUserInfo == null &&
                (uri.port == -1 || uri.port in 1..65535) &&
                url.none { it.isISOControl() } &&
                url.toByteArray().size <= 2000
        }
        .getOrDefault(false)

fun quote(value: String) = "'" + value.replace("'", "'\\''") + "'"

data class Info(
    val id: String,
    val model: String,
    val maker: String,
    val name: String,
    val android: String,
    val fire: String,
    val build: String,
    val silk: String,
)

class Television(
    private val shell: Shell,
    private val journal: Journal,
    private val log: (String) -> Unit = {},
) {
    private fun property(name: String) = shell.run("getprop $name").take(128)

    fun identity(): String {
        val androidId = shell.run("settings get secure android_id")
        val serial = property("ro.serialno")
        val token =
            when {
                androidId.matches(Regex("[a-fA-F0-9]{8,16}")) &&
                    androidId != "9774d56d682e549c" &&
                    androidId.any { it != '0' } -> androidId
                serial.matches(Regex("[a-zA-Z0-9_-]{6,64}")) &&
                    !serial.equals("unknown", true) &&
                    serial.toSet().size > 1 -> serial
                else -> throw IdentityError()
            }
        return MessageDigest.getInstance("SHA-256")
            .digest("$token|${property("ro.product.model")}".toByteArray())
            .joinToString("") { "%02x".format(it) }
    }

    fun info(): Info {
        val id = identity()
        val silk =
            shell
                .run("pm list packages com.amazon")
                .lineSequence()
                .map { it.removePrefix("package:") }
                .firstOrNull { it in listOf("com.amazon.cloud9", "com.amazon.silk") }
                ?: listOf("com.amazon.cloud9", "com.amazon.silk")
                    .firstOrNull { shell.run("pm path $it").startsWith("package:") }
                    .orEmpty()
        return Info(
            id,
            property("ro.product.model"),
            property("ro.product.manufacturer"),
            shell
                .run("settings get global device_name")
                .take(80)
                .takeUnless { it == ABSENT || it.contains("Exception") }
                .orEmpty(),
            property("ro.build.version.release"),
            property("ro.build.version.fireos").ifBlank { property("ro.build.version.fireos.sdk") },
            property("ro.build.display.id"),
            silk,
        )
    }

    fun read(o: Option): String {
        val raw = shell.run("settings get ${o.path}")
        val value = raw.takeIf { it.number() || it == ABSENT } ?: ERROR
        log("get ${o.path} → $value" + if (value == ERROR) reason(raw) else "")
        return value
    }

    private fun reason(raw: String) =
        when {
            raw.contains("permission", true) || raw.contains("SecurityException") ->
                " (SecurityException)"
            raw.contains("not found") -> " (ENOENT)"
            else -> " (ERROR)"
        }

    fun readAll() = Option.entries.associateWith(::read)

    fun configure(
        id: String,
        extra: Set<Option> = emptySet(),
        restore: Boolean = false,
        preview: Map<Option, String>? = null,
    ): Map<Option, Boolean> {
        if (identity() != id) throw IdentityError()
        val existing = journal.originals(id)
        val pending = existing.toMutableMap()
        val requested =
            if (restore) pending.toMap()
            else Option.entries.filter { !it.optional || it in extra }.associateWith { it.target }
        val before = requested.keys.associateWith(::read)
        if (preview != null && before.any { (o, value) -> preview[o] != value })
            throw StalePreview()
        val changes =
            requested.filter { (o, target) ->
                val old = before.getValue(o)
                old != target && (if (restore) old != ERROR else o.supports(old))
            }
        // Persist the entire recovery plan before the first write, even if the connection drops.
        if (!restore && changes.isNotEmpty()) {
            for (o in changes.keys) pending.putIfAbsent(o, before.getValue(o))
            journal.save(id, pending)
        }
        return requested.mapValues { (o, target) ->
            val success =
                if (o !in changes) before[o] == target
                else {
                    require(target.number() || target == ABSENT)
                    val command =
                        if (target == ABSENT) "delete ${o.path}" else "put ${o.path} $target"
                    val output = shell.run("settings $command")
                    val ok =
                        output.isEmpty() ||
                            (target == ABSENT && output.matches(Regex("Deleted [0-9]+ rows?\\.?")))
                    log("$command → " + if (ok) "OK" else reason(output))
                    val actual = read(o)
                    log("${o.key}: $target → $actual")
                    if (!restore && o !in existing && actual == before[o]) {
                        pending.remove(o)
                        journal.save(id, pending)
                    }
                    ok && actual == target
                }
            if (restore && success) {
                pending.remove(o)
                journal.save(id, pending)
            }
            success
        }
    }

    private fun awake() = shell.run("dumpsys power | grep mWakefulness=") == "mWakefulness=Awake"

    private fun focus() = shell.run("dumpsys window | grep mCurrentFocus")

    fun checkDisplay(recoverPackage: String, page: String, checkActive: () -> Unit): Int {
        if (!awake()) return R.string.paused
        val window = focus()
        if (recoverPackage.isNotEmpty() && fireHome.matches(window)) {
            // Resolving Silk can take time. Recheck before interrupting a newly opened app.
            val opened = open(recoverPackage, page) {
                checkActive()
                awake() && focus() == window
            }
            return if (opened) R.string.opened else R.string.paused
        }
        if (!silkWindow.matches(window)) return R.string.paused
        checkActive()
        return if (shell.run("input keyevent 0").isEmpty()) R.string.running
        else R.string.unsupported
    }

    fun open(pkg: String, url: String = "", mayStart: () -> Boolean = { true }): Boolean {
        if (pkg !in listOf("com.amazon.cloud9", "com.amazon.silk")) throw SilkError()
        require(url.isEmpty() || validUrl(url))
        val intents =
            if (url.isEmpty())
                listOf("LEANBACK_LAUNCHER", "LAUNCHER").map {
                    "-a android.intent.action.MAIN -c android.intent.category.$it"
                }
            else listOf("-a android.intent.action.VIEW -d ${quote(url)}")
        for (intent in intents) {
            val activity =
                shell
                    .run("cmd package resolve-activity --brief $intent -p $pkg")
                    .lineSequence()
                    .lastOrNull {
                        it.startsWith("$pkg/") &&
                            it.substringAfter('/').matches(Regex("[a-zA-Z0-9_.$]+"))
                    } ?: continue
            if (!mayStart()) return false
            val output = shell.run("am start -W -n ${quote(activity)} $intent")
            if (output.contains("Status: ok", true) && !output.contains("Error:")) {
                log("Silk → OK")
                return true
            }
        }
        throw SilkError()
    }
}

private val fireHome = Regex("""mCurrentFocus=Window\{[^}]*\scom\.amazon\.tv\.launcher/[^}]+\}""")
private val silkWindow = Regex("""mCurrentFocus=Window\{[^}]*\scom\.amazon\.(cloud9|silk)/[^}]+\}""")
