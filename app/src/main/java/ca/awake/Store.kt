package ca.awake

import android.content.Context

class Store(context: Context) : Journal {
    private val prefs = context.getSharedPreferences("devices", Context.MODE_PRIVATE)

    fun get(key: String) = prefs.getString(key, "").orEmpty()

    fun put(key: String, value: String) = prefs.edit().putString(key, value).apply()

    fun saved() =
        prefs.getStringSet("known", emptySet()).orEmpty().map { id ->
            Device(get("$id.ip"), get("$id.port").toIntOrNull() ?: 5555, get("$id.label"), id)
        }

    fun remember(d: Device) {
        val id = d.id
        prefs
            .edit()
            .putStringSet("known", prefs.getStringSet("known", emptySet()).orEmpty() + id)
            .putString("$id.ip", d.ip)
            .putString("$id.port", d.port.toString())
            .putString("$id.label", d.name)
            .putLong("$id.seen", System.currentTimeMillis())
            .apply()
    }

    fun forget(id: String) {
        val edit =
            prefs
                .edit()
                .putStringSet("known", prefs.getStringSet("known", emptySet()).orEmpty() - id)
        for (key in listOf("ip", "port", "label", "url", "auto", "seen", "last")) edit.remove(
            "$id.$key"
        )
        edit.apply()
    }

    fun timestamp(key: String) = prefs.getLong(key, 0L)

    fun mark(key: String) = prefs.edit().putLong(key, System.currentTimeMillis()).apply()

    override fun originals(id: String) =
        Option.entries
            .mapNotNull { o -> prefs.getString("$id.${o.key}", null)?.let { o to it } }
            .toMap()

    override fun save(id: String, values: Map<Option, String>) {
        val edit = prefs.edit()
        if (originals(id).isEmpty()) edit.putLong("$id.backup", System.currentTimeMillis())
        Option.entries.forEach { edit.putString("$id.${it.key}", values[it]) }
        if (!edit.commit()) throw BackupError()
    }
}
