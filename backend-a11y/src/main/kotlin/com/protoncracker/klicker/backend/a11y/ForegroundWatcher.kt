package com.protoncracker.klicker.backend.a11y

/** Thread-safe stream of TYPE_WINDOW_STATE_CHANGED package notifications; retains zero history. */
public object ForegroundWatcher {
    public fun interface Listener {
        /** Receives a non-blank foreground package name observed from window state changes.
         * Implementations must be fast, non-blocking, and avoid throwing back to the service. */
        public fun onForegroundPackage(packageName: String)
    }

    private val lock = Any()

    @Volatile
    private var listeners: Array<Listener> = emptyArray()

    /** Registers a listener if not already present by identity.
     * Thread-safe; O(L) copy on mutation. Never blocks window-change delivery on locks. */
    public fun addListener(listener: Listener) {
        synchronized(lock) {
            val current = listeners
            for (index in current.indices) {
                if (current[index] === listener) return
            }
            val updated = arrayOfNulls<Listener>(current.size + 1)
            for (index in current.indices) {
                updated[index] = current[index]
            }
            updated[current.size] = listener
            @Suppress("UNCHECKED_CAST")
            listeners = updated as Array<Listener>
        }
    }

    /** Removes a previously registered listener by identity.
     * Thread-safe; no-op if absent. Does not disturb in-flight snapshots. */
    public fun removeListener(listener: Listener) {
        synchronized(lock) {
            val current = listeners
            var matchIndex = -1
            for (index in current.indices) {
                if (current[index] === listener) {
                    matchIndex = index
                    break
                }
            }
            if (matchIndex < 0) return
            if (current.size == 1) {
                listeners = emptyArray()
                return
            }
            val updated = arrayOfNulls<Listener>(current.size - 1)
            var writeIndex = 0
            for (index in current.indices) {
                if (index != matchIndex) {
                    updated[writeIndex] = current[index]
                    writeIndex++
                }
            }
            @Suppress("UNCHECKED_CAST")
            listeners = updated as Array<Listener>
        }
    }

    /** Validates an incoming window-state package name and notifies registered listeners.
     * Rejects null or blank values; retains zero foreground history or package references. */
    public fun onWindowStateChanged(packageName: String?) {
        if (packageName == null || packageName.isBlank()) return
        val snapshot = listeners
        for (index in snapshot.indices) {
            try {
                snapshot[index].onForegroundPackage(packageName)
            } catch (_: Throwable) {
                // Isolate listener failures from the AccessibilityService callback thread.
            }
        }
    }

    /** Deterministically maps a foreground package name to the first matching profile ID.
     * Pure O(B); returns null for null/blank package names or when no non-blank binding matches. */
    public fun resolveProfileId(packageName: String?, bindings: List<Pair<String, String>>): String? {
        if (packageName == null || packageName.isBlank()) return null
        for (index in bindings.indices) {
            val entry = bindings[index]
            if (entry.first == packageName && entry.second.isNotBlank()) {
                return entry.second
            }
        }
        return null
    }
}
