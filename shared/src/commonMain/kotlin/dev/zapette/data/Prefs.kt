package dev.zapette.data

interface KeyValueStore {
    fun getString(key: String): String?
    fun getLong(key: String, default: Long): Long
    fun getStringSet(key: String): Set<String>?
    fun putString(key: String, value: String)
    fun putLong(key: String, value: Long)
    fun putStringSet(key: String, value: Set<String>)
    fun remove(vararg keys: String)
}

class Prefs(private val store: KeyValueStore) {

    var account: Account?
        get() {
            val server = store.getString("server") ?: return null
            val user = store.getString("username") ?: return null
            val pass = store.getString("password") ?: return null
            return Account(server, user, pass)
        }
        set(value) {
            if (value == null) {
                store.remove("server", "username", "password")
            } else {
                store.putString("server", value.server)
                store.putString("username", value.username)
                store.putString("password", value.password)
            }
        }

    var liveFormat: LiveFormat
        get() = runCatching { LiveFormat.valueOf(store.getString("live_format") ?: "TS") }
            .getOrDefault(LiveFormat.TS)
        set(value) = store.putString("live_format", value.name)

    var userAgent: String
        get() = store.getString("user_agent")?.takeIf { it.isNotBlank() } ?: Http.DEFAULT_USER_AGENT
        set(value) = store.putString("user_agent", value)

    var language: String?
        get() = store.getString("language")
        set(value) = if (value == null) store.remove("language") else store.putString("language", value)

    fun favorites(kind: Kind): Set<String> = store.getStringSet("fav_${kind.name}")?.toSet() ?: emptySet()

    fun toggleFavorite(kind: Kind, id: String): Boolean {
        val current = favorites(kind).toMutableSet()
        val added = if (id in current) {
            current.remove(id); false
        } else {
            current.add(id); true
        }
        store.putStringSet("fav_${kind.name}", current)
        return added
    }

    fun position(key: String): Long = store.getLong("pos_$key", 0L)

    fun savePosition(key: String, positionMs: Long) = store.putLong("pos_$key", positionMs)

    fun clearPosition(key: String) = store.remove("pos_$key")
}
