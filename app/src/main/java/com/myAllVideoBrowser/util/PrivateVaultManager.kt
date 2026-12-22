package com.myAllVideoBrowser.util

import java.security.MessageDigest
import java.security.SecureRandom
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PrivateVaultManager @Inject constructor(
    private val sharedPrefHelper: SharedPrefHelper
) {
    companion object {
        const val MIN_PIN_LENGTH = 4
        const val MAX_PIN_LENGTH = 8

        fun isValidPinFormat(pin: String): Boolean {
            return pin.length in MIN_PIN_LENGTH..MAX_PIN_LENGTH && pin.all { it.isDigit() }
        }

        fun generateSaltHex(): String {
            val bytes = ByteArray(16)
            SecureRandom().nextBytes(bytes)
            return bytes.joinToString("") { "%02x".format(it) }
        }

        fun hashPin(pin: String, saltHex: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val bytes = digest.digest("$saltHex:$pin".toByteArray(Charsets.UTF_8))
            return bytes.joinToString("") { "%02x".format(it) }
        }

        fun verifyHash(pin: String, saltHex: String, expectedHashHex: String): Boolean {
            if (saltHex.isEmpty() || expectedHashHex.isEmpty()) return false
            val computed = hashPin(pin, saltHex).toByteArray(Charsets.UTF_8)
            val expected = expectedHashHex.toByteArray(Charsets.UTF_8)
            return MessageDigest.isEqual(computed, expected)
        }
    }

    @Volatile
    private var unlockedSession: Boolean = false

    fun isLockEnabled(): Boolean {
        return sharedPrefHelper.getIsPrivateVaultLockEnabled() &&
            sharedPrefHelper.getPrivateVaultPinHash().isNotEmpty()
    }

    fun isUnlocked(): Boolean {
        return !isLockEnabled() || unlockedSession
    }

    fun setPin(pin: String): Boolean {
        if (!isValidPinFormat(pin)) return false
        val salt = generateSaltHex()
        val hash = hashPin(pin, salt)
        sharedPrefHelper.setPrivateVaultPin(salt, hash)
        sharedPrefHelper.setIsPrivateVaultLockEnabled(true)
        unlockedSession = true
        return true
    }

    fun verifyPin(pin: String): Boolean {
        val salt = sharedPrefHelper.getPrivateVaultPinSalt()
        val hash = sharedPrefHelper.getPrivateVaultPinHash()
        val matched = verifyHash(pin, salt, hash)
        if (matched) {
            unlockedSession = true
        }
        return matched
    }

    fun unlockByDeviceCredential() {
        if (isLockEnabled()) {
            unlockedSession = true
        }
    }

    fun disableLock() {
        sharedPrefHelper.clearPrivateVaultPin()
        unlockedSession = false
    }

    fun lock() {
        unlockedSession = false
    }
}
