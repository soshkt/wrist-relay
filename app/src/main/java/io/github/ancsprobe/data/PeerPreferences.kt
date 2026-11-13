package io.github.ancsprobe.data

import android.content.Context
import androidx.core.content.edit

data class SavedPeer(val address: String)

/** Stores the exact onboarded iPhone and bounded relay state; it is never used for discovery. */
class PeerPreferences(context: Context) {
    private val preferences = context.getSharedPreferences("paired_iphone", Context.MODE_PRIVATE)

    init {
        // NotificationUID is valid only inside one ANCS session. Older builds persisted it
        // across reconnects, which can both suppress new notifications and replay old ones
        // when iOS restarts its UID sequence.
        if (preferences.contains(KEY_LEGACY_OBSERVED_NOTIFICATION_UIDS) ||
            preferences.contains(KEY_LEGACY_INITIAL_SYNC_COMPLETE)
        ) {
            preferences.edit {
                remove(KEY_LEGACY_OBSERVED_NOTIFICATION_UIDS)
                remove(KEY_LEGACY_INITIAL_SYNC_COMPLETE)
            }
        }
    }

    fun load(): SavedPeer? = preferences.getString(KEY_ADDRESS, null)?.let(::SavedPeer)

    fun save(address: String) {
        val addressChanged = preferences.getString(KEY_ADDRESS, null) != address
        preferences.edit {
            putString(KEY_ADDRESS, address)
            putBoolean(KEY_AUTO_RECONNECT, true)
            if (addressChanged) {
                remove(KEY_LAST_DISCONNECT_TIME_MILLIS)
            }
        }
    }

    fun shouldAutoReconnect(): Boolean =
        load() != null && preferences.getBoolean(KEY_AUTO_RECONNECT, true)

    fun setAutoReconnect(enabled: Boolean) {
        preferences.edit { putBoolean(KEY_AUTO_RECONNECT, enabled) }
    }

    fun recordDisconnectTime(timestampMillis: Long) {
        if (!preferences.contains(KEY_LAST_DISCONNECT_TIME_MILLIS)) {
            preferences.edit { putLong(KEY_LAST_DISCONNECT_TIME_MILLIS, timestampMillis) }
        }
    }

    /**
     * Returns a disconnect boundary exactly once for the next ANCS session.
     *
     * Consuming it prevents a stale boundary from being reused after an abrupt process death,
     * where the true start of the offline gap is unknowable and replaying is therefore unsafe.
     */
    fun consumeDisconnectTime(): Long? {
        if (!preferences.contains(KEY_LAST_DISCONNECT_TIME_MILLIS)) return null
        val value = preferences.getLong(KEY_LAST_DISCONNECT_TIME_MILLIS, 0L).takeIf { it > 0L }
        preferences.edit { remove(KEY_LAST_DISCONNECT_TIME_MILLIS) }
        return value
    }

    fun clear() {
        preferences.edit { clear() }
    }

    private companion object {
        const val KEY_ADDRESS = "address"
        const val KEY_AUTO_RECONNECT = "auto_reconnect"
        const val KEY_LAST_DISCONNECT_TIME_MILLIS = "last_disconnect_time_millis"
        const val KEY_LEGACY_OBSERVED_NOTIFICATION_UIDS = "observed_notification_uids"
        const val KEY_LEGACY_INITIAL_SYNC_COMPLETE = "initial_sync_complete"
    }
}
