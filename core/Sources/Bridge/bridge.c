#include <jni.h>
#include <stdint.h>

extern uint8_t *karting_parse(const uint8_t *, int32_t, int64_t, const char *, int64_t, int32_t, int32_t *);
extern void karting_release(uint8_t *);

// Byte arrays preserve UTF-8 including embedded NULs and supplementary characters.
JNIEXPORT jbyteArray JNICALL Java_com_panandafog_karting_NativeArchive_decode(
    JNIEnv *env, jclass type, jbyteArray input, jlong heatID, jstring track, jlong cursor, jint kind
) {
    if (!input || !track) return NULL;
    jsize count = (*env)->GetArrayLength(env, input);
    if (count < 1) return NULL;
    jbyte *bytes = (*env)->GetByteArrayElements(env, input, NULL);
    if (!bytes) return NULL;
    const char *key = (*env)->GetStringUTFChars(env, track, NULL);
    if (!key) {
        (*env)->ReleaseByteArrayElements(env, input, bytes, JNI_ABORT);
        return NULL;
    }
    int32_t length = 0;
    uint8_t *output = karting_parse((const uint8_t *)bytes, count, heatID, key, cursor, kind, &length);
    (*env)->ReleaseStringUTFChars(env, track, key);
    (*env)->ReleaseByteArrayElements(env, input, bytes, JNI_ABORT);
    if (!output) return NULL;
    jbyteArray result = (*env)->NewByteArray(env, length);
    if (result) (*env)->SetByteArrayRegion(env, result, 0, length, (const jbyte *)output);
    karting_release(output);
    return result;
}

extern void karting_close_stream(int64_t);

JNIEXPORT void JNICALL Java_com_panandafog_karting_NativeArchive_closeStream(
    JNIEnv *env, jclass type, jlong stream
) {
    karting_close_stream(stream);
}
