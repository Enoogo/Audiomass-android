#include <jni.h>
#include <stdint.h>
#include <stdio.h>
#include <lame.h>
#include <rnnoise.h>

#define FN(n) Java_io_github_enoogo_audiomass_NativeAudio_##n
JNIEXPORT jlong JNICALL FN(openEncoder)(JNIEnv *env, jobject self, jint channels, jint kbps) {
    lame_t p = lame_init();
    if (!p) return 0;
    lame_set_write_id3tag_automatic(p,0);
    if (lame_set_num_channels(p, channels) < 0 || lame_set_in_samplerate(p,48000) < 0 ||
        lame_set_out_samplerate(p,48000) < 0 || lame_set_brate(p,kbps) < 0 ||
        lame_set_mode(p, channels == 1 ? MONO : JOINT_STEREO) < 0 ||
        lame_set_bWriteVbrTag(p,1) < 0 || lame_set_quality(p,2) < 0 || lame_init_params(p) < 0) {
        lame_close(p);
        return 0;
    }
    return (jlong)(intptr_t)p;
}
JNIEXPORT jint JNICALL FN(encode)(JNIEnv *env,jobject self,jlong handle,jfloatArray pcm,jint frames,jbyteArray result) {
    lame_t p = (lame_t)(intptr_t)handle;
    if (!p || frames<0 || frames>2048 || (*env)->GetArrayLength(env,pcm)<frames*2) return -1;
    unsigned char bits[12288];
    if ((*env)->GetArrayLength(env,result)<sizeof(bits)) return -1;
    int n;
    if (!frames) n = lame_encode_flush(p,bits,sizeof(bits));
    else {
        float buf[4096];
        (*env)->GetFloatArrayRegion(env,pcm,0,frames*2,buf);
        if (lame_get_num_channels(p) == 1) {
            for (int i=0;i<frames;i++) buf[i]=.5f*(buf[2*i]+buf[2*i+1]);
            n=lame_encode_buffer_ieee_float(p,buf,buf,frames,bits,sizeof(bits));
        } else n=lame_encode_buffer_interleaved_ieee_float(p,buf,frames,bits,sizeof(bits));
    }
    if (n>0) (*env)->SetByteArrayRegion(env,result,0,n,(jbyte*)bits);
    return n;
}
JNIEXPORT void JNICALL FN(closeEncoder)(JNIEnv *env,jobject self,jlong p) {
    lame_close((lame_t)(intptr_t)p);
}
JNIEXPORT jint JNICALL FN(finalHeader)(JNIEnv *env,jobject self,jlong p,jbyteArray dst) {
    unsigned char buf[4096];
    size_t n=lame_get_lametag_frame((lame_t)(intptr_t)p,buf,sizeof(buf));
    if (!n || n>sizeof(buf) || n>(size_t)(*env)->GetArrayLength(env,dst)) return -1;
    (*env)->SetByteArrayRegion(env,dst,0,(jsize)n,(jbyte*)buf);
    return (jint)n;
}
JNIEXPORT jlong JNICALL FN(openDenoiser)(JNIEnv *env,jobject self) {
    return (jlong)(intptr_t)rnnoise_create(NULL);
}
JNIEXPORT void JNICALL FN(denoise)(JNIEnv *env,jobject self,jlong p,jfloatArray x) {
    if (!p || (*env)->GetArrayLength(env,x)!=480) return;
    float buf[480];
    (*env)->GetFloatArrayRegion(env,x,0,480,buf);
    rnnoise_process_frame((DenoiseState*)(intptr_t)p,buf,buf);
    (*env)->SetFloatArrayRegion(env,x,0,480,buf);
}
JNIEXPORT void JNICALL FN(closeDenoiser)(JNIEnv *env,jobject self,jlong p) {
    if (p) rnnoise_destroy((DenoiseState*)(intptr_t)p);
}
