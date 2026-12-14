#include <jni.h>
#include <stdlib.h>
#include "yz_lame.h"

#define FN(name) Java_com_xingjunyue_yinzhuan_Lame_##name

JNIEXPORT jlong JNICALL FN(open)(JNIEnv *env, jclass c, jint inRate, jint ch, jint outRate, jint kbps) {
    return (jlong)(intptr_t)yz_open(inRate, ch, outRate, kbps);
}

// pcm: interleaved 16-bit samples, frames = samples per channel. Returns bytes written to out, <0 on error.
JNIEXPORT jint JNICALL FN(encode)(JNIEnv *env, jclass c, jlong h, jshortArray pcm, jint frames, jint ch, jbyteArray out) {
    jshort *p = (*env)->GetShortArrayElements(env, pcm, NULL);
    jbyte *o = (*env)->GetByteArrayElements(env, out, NULL);
    int n = yz_encode((lame_t)(intptr_t)h, p, frames, ch, (unsigned char *)o, (*env)->GetArrayLength(env, out));
    (*env)->ReleaseShortArrayElements(env, pcm, p, JNI_ABORT);
    (*env)->ReleaseByteArrayElements(env, out, o, 0);
    return n;
}

JNIEXPORT jint JNICALL FN(flush)(JNIEnv *env, jclass c, jlong h, jbyteArray out) {
    jbyte *o = (*env)->GetByteArrayElements(env, out, NULL);
    int n = yz_flush((lame_t)(intptr_t)h, (unsigned char *)o, (*env)->GetArrayLength(env, out));
    (*env)->ReleaseByteArrayElements(env, out, o, 0);
    return n;
}

JNIEXPORT void JNICALL FN(close)(JNIEnv *env, jclass c, jlong h) { yz_close((lame_t)(intptr_t)h); }

#include "yz_flac.h"

JNIEXPORT jlong JNICALL FN(flacOpen)(JNIEnv *env, jclass c, jint fd) { return (jlong)(intptr_t)yz_flac_open(fd); }

// info[0]=rate, info[1]=channels, info[2]=bits, info[3]=total frames (0 if unknown)
JNIEXPORT void JNICALL FN(flacInfo)(JNIEnv *env, jclass c, jlong h, jlongArray info) {
    void *f = (void *)(intptr_t)h;
    jlong v[4] = { yz_flac_rate(f), yz_flac_channels(f), yz_flac_bits(f), yz_flac_frames(f) };
    (*env)->SetLongArrayRegion(env, info, 0, 4, v);
}

JNIEXPORT jint JNICALL FN(flacRead)(JNIEnv *env, jclass c, jlong h, jfloatArray out, jint maxFrames) {
    jfloat *o = (*env)->GetFloatArrayElements(env, out, NULL);
    long n = yz_flac_read((void *)(intptr_t)h, o, maxFrames);
    (*env)->ReleaseFloatArrayElements(env, out, o, 0);
    return (jint)n;
}

JNIEXPORT void JNICALL FN(flacClose)(JNIEnv *env, jclass c, jlong h) { yz_flac_close((void *)(intptr_t)h); }

JNIEXPORT jint JNICALL FN(encodeFloat)(JNIEnv *env, jclass c, jlong h, jfloatArray pcm, jint frames, jint ch, jbyteArray out) {
    jfloat *p = (*env)->GetFloatArrayElements(env, pcm, NULL);
    jbyte *o = (*env)->GetByteArrayElements(env, out, NULL);
    int n = yz_encode_float((lame_t)(intptr_t)h, p, frames, ch, (unsigned char *)o, (*env)->GetArrayLength(env, out));
    (*env)->ReleaseFloatArrayElements(env, pcm, p, JNI_ABORT);
    (*env)->ReleaseByteArrayElements(env, out, o, 0);
    return n;
}
