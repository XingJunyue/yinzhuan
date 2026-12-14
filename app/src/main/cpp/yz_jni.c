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
