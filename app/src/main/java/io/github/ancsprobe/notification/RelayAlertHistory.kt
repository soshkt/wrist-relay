package io.github.ancsprobe.notification

/** Silences updates to a notification already posted in the current ANCS session. */
internal class RelayAlertHistory {
    private val postedUids = mutableSetOf<Long>()

    fun post(uid: Long, publish: (silent: Boolean) -> Boolean): Boolean {
        if (!publish(uid in postedUids)) return false
        postedUids += uid
        return true
    }

    fun forget(uid: Long) {
        postedUids -= uid
    }

    fun reset() {
        postedUids.clear()
    }
}
