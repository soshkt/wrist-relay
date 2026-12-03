package io.github.ancsprobe.notification

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RelayAlertHistoryTest {
    private val history = RelayAlertHistory()
    private val silent = mutableListOf<Boolean>()
    private fun post(uid: Long) = history.post(uid) { silent.add(it) }

    @Test
    fun repeatUidIsSilentButDifferentUidStillAlerts() {
        assertTrue(post(10))
        assertTrue(post(10))
        assertTrue(post(11))
        assertEquals(listOf(false, true, false), silent)
    }

    @Test
    fun removalAndNewSessionAllowAnAlertEvenWhenUidIsReused() {
        post(10)
        history.forget(10)
        post(10)
        history.reset()
        post(10)
        assertEquals(listOf(false, false, false), silent)
    }

    @Test
    fun forgettingOneUidKeepsOthersSilent() {
        post(10)
        post(11)
        history.forget(99)
        history.forget(10)
        post(10)
        post(11)
        assertEquals(listOf(false, false, false, true), silent)
    }

    @Test
    fun failedPostDoesNotSilenceTheNextSuccessfulPost() {
        assertFalse(history.post(10) { false })
        post(10)
        post(10)
        assertEquals(listOf(false, true), silent)
    }
}
