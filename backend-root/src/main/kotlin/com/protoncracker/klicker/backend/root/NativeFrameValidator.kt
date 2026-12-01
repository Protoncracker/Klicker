package com.protoncracker.klicker.backend.root

internal object NativeFrameValidator {
    init {
        System.loadLibrary("klicker_frame_jni")
    }

    @JvmName("nativeValidateFrame")
    internal external fun nativeValidateFrame(bytes: ByteArray, length: Int): Int

    @JvmName("nativeValidateNullBuffer")
    internal external fun nativeValidateNullBuffer(): Int

    @JvmName("nativeCrc32")
    internal external fun nativeCrc32(bytes: ByteArray, offset: Int, length: Int): Int
}
