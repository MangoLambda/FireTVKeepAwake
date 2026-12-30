package ca.awake

/** Per-attempt metadata only. Never pass a payload, address or exception message to event(). */
internal class AdbTrace {
    private val started = System.nanoTime()
    private val start = mutableListOf<String>()
    private val recent = ArrayDeque<String>()
    private var omitted = 0

    @Synchronized
    fun event(detail: String) {
        val ms = (System.nanoTime() - started) / 1_000_000
        val line = "+${ms}ms $detail"
        if (start.size < 12) start.add(line)
        else {
            if (recent.size == 84) {
                recent.removeFirst()
                omitted++
            }
            recent.addLast(line)
        }
    }

    @Synchronized
    fun snapshot(): String = buildString {
        start.forEach { appendLine(it) }
        if (omitted > 0) appendLine("... $omitted events omitted ...")
        recent.forEach { appendLine(it) }
    }

    fun failure(error: Exception, api: Int): String {
        val reason = if (error is ProtocolError) error.reason else error.javaClass.simpleName
        event("FAIL $reason")
        return "Fire TV Keep Awake ${BuildConfig.VERSION_NAME} • Android API $api\n" + snapshot()
    }

    fun operation(command: String): String =
        when {
            command == "settings get secure android_id" -> "identity"
            command == "settings get global device_name" -> "device-name"
            command == "getprop ro.serialno" -> "serial"
            command == "getprop ro.product.model" -> "model"
            command.startsWith("getprop ") -> "property"
            command.startsWith("settings get ") -> "read-setting"
            command.startsWith("settings put ") -> "write-setting"
            command.startsWith("settings delete ") -> "delete-setting"
            command.startsWith("pm ") -> "package"
            command.startsWith("cmd package ") -> "resolve"
            command.startsWith("am start ") -> "launch"
            else -> "shell"
        }
}
