package com.prajwal.utilities.tools.wealthtracker

import android.content.Intent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class BiometricSessionManagerTest {

    @Before
    fun setUp() {
        BiometricSessionManager.resetForTesting()
    }

    @Test
    fun `session starts locked`() {
        assertFalse(BiometricSessionManager.isAuthenticated.value)
    }

    @Test
    fun `stays unlocked when no screen lock event occurs`() {
        BiometricSessionManager.setAuthenticated(true)
        assertTrue(BiometricSessionManager.isAuthenticated.value)
    }

    @Test
    fun `locks immediately on screen off when keyguard or device is already locked`() {
        BiometricSessionManager.setAuthenticated(true)
        BiometricSessionManager.onScreenEvent(
            action = Intent.ACTION_SCREEN_OFF,
            isKeyguardLocked = true,
            isDeviceLocked = true
        )
        assertFalse(BiometricSessionManager.isAuthenticated.value)
    }

    @Test
    fun `locks on screen on when keyguard engaged after screen off`() {
        BiometricSessionManager.setAuthenticated(true)
        BiometricSessionManager.onScreenEvent(
            action = Intent.ACTION_SCREEN_OFF,
            isKeyguardLocked = false,
            isDeviceLocked = false
        )
        // Before keyguard locks / screen wakes, remains unlocked until confirmed locked
        assertTrue(BiometricSessionManager.isAuthenticated.value)

        BiometricSessionManager.onScreenEvent(
            action = Intent.ACTION_SCREEN_ON,
            isKeyguardLocked = true,
            isDeviceLocked = true
        )
        assertFalse(BiometricSessionManager.isAuthenticated.value)
    }

    @Test
    fun `stays unlocked if screen turns back on before device locks`() {
        BiometricSessionManager.setAuthenticated(true)
        BiometricSessionManager.onScreenEvent(
            action = Intent.ACTION_SCREEN_OFF,
            isKeyguardLocked = false,
            isDeviceLocked = false
        )
        BiometricSessionManager.onScreenEvent(
            action = Intent.ACTION_SCREEN_ON,
            isKeyguardLocked = false,
            isDeviceLocked = false
        )
        assertTrue(BiometricSessionManager.isAuthenticated.value)
    }

    @Test
    fun `locks on user present even if screen-on happened after biometric keyguard dismissal`() {
        BiometricSessionManager.setAuthenticated(true)
        BiometricSessionManager.onScreenEvent(
            action = Intent.ACTION_SCREEN_OFF,
            isKeyguardLocked = false,
            isDeviceLocked = false
        )
        BiometricSessionManager.onScreenEvent(
            action = Intent.ACTION_SCREEN_ON,
            isKeyguardLocked = false,
            isDeviceLocked = false
        )
        BiometricSessionManager.onScreenEvent(
            action = Intent.ACTION_USER_PRESENT,
            isKeyguardLocked = false,
            isDeviceLocked = false
        )
        assertFalse(BiometricSessionManager.isAuthenticated.value)
    }
}
