# Klicker R8/ProGuard rules — keeps manifest/AIDL/JNI entry points while preserving the <= 8 MB APK budget.

# Klicker application, service, and receiver entry points.
-keep class com.protoncracker.klicker.app.KlickerApp { <init>(); }
-keep class com.protoncracker.klicker.app.MainActivity { <init>(); }
-keep class com.protoncracker.klicker.backend.a11y.KlickerService { <init>(); }
-keep class com.protoncracker.klicker.app.resilience.BootReceiver { <init>(); }

# Compose runtime stability & snapshot/composable metadata.
-keepclassmembers class * {
    @androidx.compose.runtime.Composable <methods>;
}
-dontwarn androidx.compose.**

# Shizuku binder & provider entry points (isolated to :backend-shizuku).
-keep class rikka.shizuku.** { *; }
-dontwarn rikka.shizuku.**

# Vendored hidden InputManager AIDL stub/proxy (must remain intact for transaction ordering).
-keep class android.hardware.input.IInputManager** { *; }
