package com.protoncracker.klicker.model

public data class RecordedContact(public val offsetNanos: Long, public val point: Point, public val durationNanos: Long)

public class Macro private constructor(
    public val id: String, public val name: String, public val captureScreen: Screen,
    public val contacts: List<RecordedContact>, public val formatVersion: Int,
) {
    public companion object {
        public const val MAX_CONTACTS: Int = 10_000

        /** Copies 1..10,000 ordered contacts within a positive capture screen.
         * IDs are filesystem-safe ASCII; names allow ordinary Unicode without controls.
         * Refuses null contacts, overflow, invalid dimensions/identity/version/timing.
         * Pure bounded O(N); returns configuration/allocation errors and owns its snapshot.
         * Caller must exclude concurrent input mutation for the duration of this call. */
        public fun create(id: String, name: String, captureWidth: Long, captureHeight: Long,
            contacts: List<RecordedContact?>, formatVersion: Int = 1): Result<Macro, McError> = modelResult {
            if (!ModelText.identityValid(id) || !ModelText.nameValid(name) || formatVersion != 1) {
                return@modelResult invalid(ConfigField.Macro, -1, MAX_CONTACTS.toLong())
            }
            val screen = when (val result = Screen.create(captureWidth, captureHeight)) {
                is Result.Err -> return@modelResult result
                is Result.Ok -> result.value
            }
            val owned = when (val result = snapshot(contacts, 1, MAX_CONTACTS, ConfigField.Macro)) {
                is Result.Err -> return@modelResult result
                is Result.Ok -> result.value
            }
            var previous = 0L
            for (contact in owned) {
                if (contact.offsetNanos < previous || contact.durationNanos <= 0 ||
                    contact.offsetNanos > Long.MAX_VALUE - contact.durationNanos) {
                    return@modelResult invalid(ConfigField.Macro, contact.offsetNanos, Long.MAX_VALUE)
                }
                val error = contact.point.boundsError(screen)
                if (error != null) return@modelResult Result.Err(error)
                previous = contact.offsetNanos
            }
            Result.Ok(Macro(id, name, screen, owned, formatVersion))
        }
    }
}
