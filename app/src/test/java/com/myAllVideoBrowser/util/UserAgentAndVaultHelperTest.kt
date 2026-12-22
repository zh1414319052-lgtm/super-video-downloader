package com.myAllVideoBrowser.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UserAgentAndVaultHelperTest {

    @Test
    fun userAgentPresetResolutionMatchesExpectations() {
        assertNull(UserAgentHelper.resolveWebViewUserAgent(UserAgentPreset.DEFAULT, "", false))
        assertEquals(
            UserAgentHelper.IOS_SAFARI_UA,
            UserAgentHelper.resolveWebViewUserAgent(UserAgentPreset.IOS_SAFARI, "", false)
        )
        assertEquals(
            UserAgentHelper.DESKTOP_CHROME_UA,
            UserAgentHelper.resolveWebViewUserAgent(UserAgentPreset.IOS_SAFARI, "", true)
        )
        assertEquals(
            "MyCustomUA/1.0",
            UserAgentHelper.resolveWebViewUserAgent(UserAgentPreset.CUSTOM, "  MyCustomUA/1.0  ", false)
        )
        assertNull(UserAgentHelper.resolveWebViewUserAgent(UserAgentPreset.CUSTOM, "   ", false))
    }

    @Test
    fun privateVaultPinFormatAndSaltedHashVerification() {
        assertFalse(PrivateVaultManager.isValidPinFormat("123"))
        assertFalse(PrivateVaultManager.isValidPinFormat("123456789"))
        assertFalse(PrivateVaultManager.isValidPinFormat("12ab"))
        assertTrue(PrivateVaultManager.isValidPinFormat("2580"))
        assertTrue(PrivateVaultManager.isValidPinFormat("12345678"))

        val salt1 = PrivateVaultManager.generateSaltHex()
        val salt2 = PrivateVaultManager.generateSaltHex()
        assertNotEquals(salt1, salt2)
        val hash = PrivateVaultManager.hashPin("2580", salt1)
        assertTrue(PrivateVaultManager.verifyHash("2580", salt1, hash))
        assertFalse(PrivateVaultManager.verifyHash("9999", salt1, hash))
        assertFalse(PrivateVaultManager.verifyHash("2580", salt2, hash))
    }
}
