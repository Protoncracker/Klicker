package com.protoncracker.klicker.app.resilience

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.protoncracker.klicker.app.KlickerApp
import com.protoncracker.klicker.model.ErrResilience

/** Non-exported receiver restoring readiness on ACTION_BOOT_COMPLETED; never starts an Activity or dispatch. */
public class BootReceiver : BroadcastReceiver() {
    /** Processes ACTION_BOOT_COMPLETED within the broadcast window and ignores all other actions.
     * Inputs: Android Context and Intent.
     * Returns: Unit.
     * Errors: never throws; failures become ErrResilience.BootRestoreFailed recorded in EventRing.
     * Side effects: delegates to Wiring.onBootCompleted(context).
     * Invariants: cannot transition RunState to Running and cannot call startActivity. */
    public override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null || intent?.action != Intent.ACTION_BOOT_COMPLETED) {
            return
        }
        try {
            KlickerApp.from(context).wiring.onBootCompleted(context)
        } catch (_: Throwable) {
            try {
                KlickerApp.fromOrNull(context)?.wiring?.eventRing?.recordError(
                    TAG,
                    ErrResilience.BootRestoreFailed("boot_receiver").toString(),
                )
            } catch (_: Throwable) {
                // Never propagate exceptions out of BroadcastReceiver.onReceive.
            }
        }
    }

    private companion object {
        private const val TAG: String = "BootReceiver"
    }
}
