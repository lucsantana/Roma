// SPDX-License-Identifier: GPL-3.0-or-later
#include <jni.h>
#include <vector>
#include "roma/include/RomaAudio.h"

extern "C" JNIEXPORT jlong JNICALL Java_org_roma_messenger_audio_AudioNative_create(JNIEnv*, jobject, jboolean sstv) {
    return reinterpret_cast<jlong>(roma_audio_create(sstv));
}
extern "C" JNIEXPORT void JNICALL Java_org_roma_messenger_audio_AudioNative_destroy(JNIEnv*, jobject, jlong handle) {
    roma_audio_destroy(reinterpret_cast<void*>(handle));
}
extern "C" JNIEXPORT jint JNICALL Java_org_roma_messenger_audio_AudioNative_feed(JNIEnv* e, jobject, jlong handle, jshortArray samples, jint count) {
    if (!samples || count < 0 || count > e->GetArrayLength(samples)) return 0;
    auto p=e->GetShortArrayElements(samples,nullptr); if(!p) return 0;
    int result=roma_audio_feed(reinterpret_cast<void*>(handle),p,count);
    e->ReleaseShortArrayElements(samples,p,JNI_ABORT); return result;
}
extern "C" JNIEXPORT jbyteArray JNICALL Java_org_roma_messenger_audio_AudioNative_text(JNIEnv* e, jobject, jlong handle) {
    uint8_t bytes[170]; int n=roma_audio_text(reinterpret_cast<void*>(handle),bytes,170);
    auto result=e->NewByteArray(n); if(result) e->SetByteArrayRegion(result,0,n,reinterpret_cast<jbyte*>(bytes)); return result;
}
extern "C" JNIEXPORT jintArray JNICALL Java_org_roma_messenger_audio_AudioNative_image(JNIEnv* e, jobject, jlong handle) {
    std::vector<uint32_t> pixels(320*240);
    int n=roma_audio_image(reinterpret_cast<void*>(handle),pixels.data(),pixels.size());
    auto result=e->NewIntArray(n); if(result) e->SetIntArrayRegion(result,0,n,reinterpret_cast<jint*>(pixels.data())); return result;
}
extern "C" JNIEXPORT jint JNICALL Java_org_roma_messenger_audio_AudioNative_lines(JNIEnv*, jobject, jlong handle) {
    return roma_audio_lines(reinterpret_cast<void*>(handle));
}
extern "C" JNIEXPORT jshortArray JNICALL Java_org_roma_messenger_audio_AudioNative_encode(JNIEnv* e, jobject, jbyteArray text, jintArray image, jint leading) {
    std::vector<int16_t> pcm(42*16000); int n=-1;
    if (image && e->GetArrayLength(image)==320*240) {
        auto p=e->GetIntArrayElements(image,nullptr); if(!p) return nullptr;
        n=roma_audio_encode_sstv(reinterpret_cast<uint32_t*>(p),320*240,leading,pcm.data(),pcm.size());
        e->ReleaseIntArrayElements(image,p,JNI_ABORT);
    } else if (text) {
        int len=e->GetArrayLength(text);
        if(len<1 || len>170) return nullptr;
        auto p=e->GetByteArrayElements(text,nullptr); if(!p) return nullptr;
        n=roma_audio_encode_text(reinterpret_cast<uint8_t*>(p),len,leading,pcm.data(),pcm.size());
        e->ReleaseByteArrayElements(text,p,JNI_ABORT);
    }
    if(n<0) return nullptr;
    auto result=e->NewShortArray(n); if(result) e->SetShortArrayRegion(result,0,n,pcm.data()); return result;
}
