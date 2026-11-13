package io.github.ancsprobe.notification

/** Preserves all 32 UID bits; NotificationManager's tag separates it from service IDs. */
object NotificationIdMapper {
    fun fromAncsUid(uid: Long): Int {
        require(uid in 0..0xffff_ffffL) { "ANCS NotificationUID must be unsigned 32-bit" }
        return uid.toInt()
    }
}
