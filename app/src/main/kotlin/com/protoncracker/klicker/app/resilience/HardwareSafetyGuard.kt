package com.protoncracker.klicker.app.resilience

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import com.protoncracker.klicker.app.diagnostics.EventRing
import com.protoncracker.klicker.app.ui.PanicKeysConfig
import com.protoncracker.klicker.model.RunState
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Hardware safety guard listening to system screen-off (Power button / lock) and physical
 * volume-change broadcasts without declaring key-event accessibility callbacks or extra permissions.
 */
public class HardwareSafetyGuard(
    context: Context?,
    private val currentState: () -> RunState,
    private val onEmergencyStop: (reason: String) -> Unit,
    private val onDisarm: () -> Unit,
    private val eventRing: EventRing? = null,
    private val panicKeysProvider: () -> PanicKeysConfig = { PanicKeysConfig() },
) {
    private val appContext: Context? = context?.applicationContext ?: context
    private val registered = AtomicBoolean(false)

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            val prevVol = intent.getIntExtra(EXTRA_PREV_VOLUME_STREAM_VALUE, -1)
            val currVol = intent.getIntExtra(EXTRA_VOLUME_STREAM_VALUE, -1)
            handleBroadcastAction(action, prevVol, currVol)
        }
    }

    /** Registers dynamic system broadcast listeners idempotently. Safe in JVM unit tests. */
    public fun start() {
        val ctx = appContext ?: return
        if (!registered.compareAndSet(false, true)) return
        try {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(ACTION_VOLUME_CHANGED)
            }
            if (Build.VERSION.SDK_INT >= 33) {
                ctx.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                ctx.registerReceiver(receiver, filter)
            }
        } catch (_: Throwable) {
            registered.set(false)
            eventRing?.recordWarn(TAG, "hardware_safety_register_failed")
        }
    }

    /** Unregisters the dynamic broadcast receiver idempotently. */
    public fun stop() {
        val ctx = appContext ?: return
        if (!registered.compareAndSet(true, false)) return
        try {
            ctx.unregisterReceiver(receiver)
        } catch (_: Throwable) {
            // Receiver already unregistered or stubbed in JVM tests.
        }
    }

    /** Pure decision hook invoked by BroadcastReceiver and unit tests. */
    internal fun handleBroadcastAction(action: String, prevVolume: Int = -1, currentVolume: Int = -1) {
        val rawKeys = panicKeysProvider()
        val keys = if (rawKeys.hasAny) rawKeys else PanicKeysConfig()
        val state = currentState()
        when (action) {
            Intent.ACTION_SCREEN_OFF -> {
                if (!keys.powerScreenOff) return
                when (state) {
                    RunState.Running, RunState.Paused, RunState.Stopping -> {
                        eventRing?.recordInfo(TAG, "hardware_stop:$REASON_SCREEN_OFF")
                        onEmergencyStop(REASON_SCREEN_OFF)
                    }
                    RunState.Armed -> {
                        eventRing?.recordInfo(TAG, "hardware_disarm:$REASON_SCREEN_OFF")
                        onDisarm()
                    }
                    else -> Unit
                }
            }
            ACTION_VOLUME_CHANGED -> {
                if (!keys.volumeUp && !keys.volumeDown) return
                if (state != RunState.Running && state != RunState.Paused) return
                val hasExtras = prevVolume >= 0 && currentVolume >= 0
                val triggered = if (!hasExtras) {
                    true
                } else {
                    (currentVolume > prevVolume && keys.volumeUp) ||
                        (currentVolume < prevVolume && keys.volumeDown)
                }
                if (triggered) {
                    eventRing?.recordInfo(TAG, "hardware_stop:$REASON_VOLUME_KEY")
                    onEmergencyStop(REASON_VOLUME_KEY)
                }
            }
        }
    }

    public companion object {
        private const val TAG: String = "HardwareSafetyGuard"
        public const val ACTION_VOLUME_CHANGED: String = "android.media.VOLUME_CHANGED_ACTION"
        public const val EXTRA_VOLUME_STREAM_VALUE: String = "android.media.EXTRA_VOLUME_STREAM_VALUE"
        public const val EXTRA_PREV_VOLUME_STREAM_VALUE: String = "android.media.EXTRA_PREV_VOLUME_STREAM_VALUE"
        public const val REASON_SCREEN_OFF: String = "screen_off"
        public const val REASON_VOLUME_KEY: String = "volume_key"

        /** Returns true only when the display is interactive and the keyguard is unlocked. */
        public fun isScreenInteractiveAndUnlocked(context: Context): Boolean {
            return try {
                val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
                if (pm != null && !pm.isInteractive) return false
                val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
                if (km != null && km.isKeyguardLocked) return false
                true
            } catch (_: Throwable) {
                true
            }
        }
    }
}
