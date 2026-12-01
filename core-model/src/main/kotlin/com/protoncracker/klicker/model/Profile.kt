package com.protoncracker.klicker.model

public class Profile private constructor(
    public val id: String, public val name: String, public val config: RunConfig, public val targetSpec: TargetSpec?,
) {
    /** Revalidates configuration against current measurements/screen. Pure bounded
     * O(N); returns configuration/allocation errors or proof owned by the caller. */
    public fun validate(capabilities: Capabilities, screen: Screen): Result<Validated<Profile>, McError> = modelResult {
        when (val result = config.validate(capabilities, screen)) {
            is Result.Err -> result
            is Result.Ok -> Result.Ok(Validated.issue(this))
        }
    }

    public companion object {
        /** Validates filesystem-safe ID, bounded display name and optional target.
         * Pure bounded O(N); immutable references are retained, no mutable input retained.
         * Returns OutOfBounds/AllocationFailed; configuration legality is checked separately. */
        public fun create(id: String, name: String, config: RunConfig, targetSpec: TargetSpec? = null): Result<Profile, McError> = modelResult {
            if (!ModelText.identityValid(id) || !ModelText.nameValid(name)) return@modelResult invalid(ConfigField.Profile, -1, 120)
            if (targetSpec != null) {
                val result = targetSpec.validate()
                if (result is Result.Err) return@modelResult result
            }
            Result.Ok(Profile(id, name, config, targetSpec))
        }
    }
}
