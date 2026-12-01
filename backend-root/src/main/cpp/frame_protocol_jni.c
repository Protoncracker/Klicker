#include "frame_protocol.h"

#include <jni.h>
#include <stddef.h>
#include <stdint.h>

JNIEXPORT jint JNICALL
Java_com_protoncracker_klicker_backend_root_NativeFrameValidator_nativeValidateFrame(
    JNIEnv *env,
    jobject thiz,
    jbyteArray bytes,
    jint length
) {
    (void)thiz;
    if (bytes == NULL) {
        return KLICKER_PROTO_ERR_NULL;
    }
    if (length < 0) {
        return KLICKER_PROTO_ERR_TRUNCATED;
    }
    jsize arr_len = (*env)->GetArrayLength(env, bytes);
    if (length > arr_len) {
        return KLICKER_PROTO_ERR_TRUNCATED;
    }
    klicker_frame_header_t header;
    if (length == 0) {
        uint8_t dummy = 0u;
        return klicker_parse_frame(&dummy, 0u, &header);
    }
    jbyte *raw = (*env)->GetByteArrayElements(env, bytes, NULL);
    if (raw == NULL) {
        return KLICKER_PROTO_ERR_NULL;
    }
    int rc = klicker_parse_frame((const uint8_t *)raw, (size_t)length, &header);
    (*env)->ReleaseByteArrayElements(env, bytes, raw, JNI_ABORT);
    return (jint)rc;
}

JNIEXPORT jint JNICALL
Java_com_protoncracker_klicker_backend_root_NativeFrameValidator_nativeValidateNullBuffer(
    JNIEnv *env,
    jobject thiz
) {
    (void)env;
    (void)thiz;
    klicker_frame_header_t header;
    return (jint)klicker_parse_frame(NULL, 0u, &header);
}

JNIEXPORT jint JNICALL
Java_com_protoncracker_klicker_backend_root_NativeFrameValidator_nativeCrc32(
    JNIEnv *env,
    jobject thiz,
    jbyteArray bytes,
    jint offset,
    jint length
) {
    (void)thiz;
    if (bytes == NULL || offset < 0 || length < 0) {
        return 0;
    }
    jsize arr_len = (*env)->GetArrayLength(env, bytes);
    if (offset > arr_len || length > arr_len - offset) {
        return 0;
    }
    if (length == 0) {
        return 0;
    }
    jbyte *raw = (*env)->GetByteArrayElements(env, bytes, NULL);
    if (raw == NULL) {
        return 0;
    }
    uint32_t crc = klicker_crc32((const uint8_t *)raw + (size_t)offset, (size_t)length);
    (*env)->ReleaseByteArrayElements(env, bytes, raw, JNI_ABORT);
    return (jint)crc;
}
