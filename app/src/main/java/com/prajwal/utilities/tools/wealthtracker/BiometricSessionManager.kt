package com.prajwal.utilities.tools.wealthtracker

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Process-wide session lock state for Wealth Tracker.
 * Keeps the tracker unlocked across app switches and in-app navigation until the
 * device itself is locked (or the app process restarts).
 */
object BiometricSessionManager {
    private val _isAuthenticated = MutableStateFlow(false)
    val isAuthenticated: StateFlow<Boolean> = _isAuthenticated.asStateFlow()

    @Volatile
    private var isRegistered = false

    @Volatile
    private var pendingScreenOff = false

    fun setAuthenticated(authenticated: Boolean) {
        _isAuthenticated.value = authenticated
        if (authenticated) {
            pendingScreenOff = false
        }
    }

    fun lock() {
        _isAuthenticated.value = false
        pendingScreenOff = false
    }

    fun ensureRegistered(context: Context) {
        if (isRegistered) return
        synchronized(this) {
            if (isRegistered) return
            val appContext = context.applicationContext
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            }
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context, intent: Intent) {
                    val action = intent.action ?: return
                    val keyguardManager = ctx.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
                    onScreenEvent(
                        action = action,
                        isKeyguardLocked = keyguardManager?.isKeyguardLocked == true,
                        isDeviceLocked = keyguardManager?.isDeviceLocked == true
                    )
                }
            }
            ContextCompat.registerReceiver(
                appContext,
                receiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            isRegistered = true
        }
    }

    internal fun onScreenEvent(
        action: String,
        isKeyguardLocked: Boolean,
        isDeviceLocked: Boolean
    ) {
        when (action) {
            Intent.ACTION_SCREEN_OFF -> {
                if (isKeyguardLocked || isDeviceLocked) {
                    lock()
                } else {
                    pendingScreenOff = true
                }
            }
            Intent.ACTION_SCREEN_ON -> {
                if (pendingScreenOff) {
                    if (isKeyguardLocked || isDeviceLocked) {
                        lock()
                    } else {
                        pendingScreenOff = false
                    }
                }
            }
            Intent.ACTION_USER_PRESENT -> {
                lock()
            }
        }
    }

    internal fun resetForTesting() {
        _isAuthenticated.value = false
        pendingScreenOff = false
    }
}
