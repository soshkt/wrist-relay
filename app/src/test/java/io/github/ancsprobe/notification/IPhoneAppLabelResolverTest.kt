package io.github.ancsprobe.notification

import io.github.ancsprobe.LocalizedStrings
import io.github.ancsprobe.R
import org.junit.Assert.assertEquals
import org.junit.Test

class IPhoneAppLabelResolverTest {
    private val strings = LocalizedStrings { resource, _ ->
        when (resource) {
            R.string.app_wechat -> "WeChat"
            R.string.app_messages -> "Messages"
            else -> error("Unexpected string resource")
        }
    }

    @Test
    fun resolvesKnownBundleIdentifiers() {
        assertEquals("WeChat", IPhoneAppLabelResolver.labelFor("com.tencent.xin", strings))
        assertEquals("Messages", IPhoneAppLabelResolver.labelFor("com.apple.MobileSMS", strings))
    }

    @Test
    fun fallsBackWithoutExposingAnEmptyTitle() {
        assertEquals("MyApp", IPhoneAppLabelResolver.labelFor("com.example.MyApp", strings))
        assertEquals("iPhone", IPhoneAppLabelResolver.labelFor(null, strings))
        assertEquals("iPhone", IPhoneAppLabelResolver.labelFor("   ", strings))
    }
}
