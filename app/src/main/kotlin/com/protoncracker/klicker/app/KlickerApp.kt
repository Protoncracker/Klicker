package com.protoncracker.klicker.app

import android.app.Application
import android.content.Context

/** Application subclass owning the single process-lifetime [Wiring] graph. */
public class KlickerApp : Application() {
    public val wiring: Wiring by lazy { Wiring.create(this) }

    /** Initializes the process-lifetime wiring graph on application creation.
     * Inputs: none. Returns: Unit. Errors: none. Side effects: instantiates Wiring lazily. */
    public override fun onCreate() {
        super.onCreate()
        wiring
    }

    public companion object {
        /** Resolves the process [KlickerApp] instance from any Android [context].
         * Inputs: Android Context.
         * Returns: KlickerApp.
         * Errors: throws IllegalStateException if not hosted in KlickerApp. */
        public fun from(context: Context): KlickerApp =
            fromOrNull(context) ?: error("Context is not hosted by KlickerApp")

        /** Resolves the process [KlickerApp] instance or null when running outside KlickerApp.
         * Inputs: Android Context.
         * Returns: KlickerApp? without throwing. */
        public fun fromOrNull(context: Context): KlickerApp? =
            (context.applicationContext as? KlickerApp) ?: (context as? KlickerApp)
    }
}
