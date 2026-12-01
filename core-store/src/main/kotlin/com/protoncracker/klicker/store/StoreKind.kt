package com.protoncracker.klicker.store

public enum class StoreKind(public val fileName: String, public val currentFormatVersion: Int) {
    Profiles("profiles.klck", 1), Macros("macros.klck", 1),
    Settings("settings.klck", 1), Cosmetics("cosmetics.klck", 1),
}
