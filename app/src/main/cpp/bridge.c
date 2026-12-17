#include <jni.h>
#include <stdint.h>
#include <stdio.h>
#include <lame.h>
#include <rnnoise.h>

#define FN(n) Java_io_github_enoogo_audiomass_NativeAudio_##n
JNIEXPORT jlong JNICALL FN(openEncoder)(JNIEnv *env, jobject self, jint channels, jint kbps, jint rate) {
    lame_t p = lame_init();
    if (!p) return 0;
    lame_set_write_id3tag_automatic(p,0);
    if (lame_set_num_channels(p, channels) < 0 || lame_set_in_samplerate(p,48000) < 0 ||
        lame_set_out_samplerate(p,rate) < 0 || lame_set_brate(p,kbps) < 0 ||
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

#include <sndfile.h>
#include <stdlib.h>
#include <unistd.h>

typedef struct {
    SNDFILE *file;
    SF_INFO info;
} Stream;

JNIEXPORT jlong JNICALL FN(openSound)(JNIEnv *env, jobject self, jint fd, jboolean write,
        jintArray params, jdouble quality) {
    if ((*env)->GetArrayLength(env, params) != 3 || lseek(fd, 0, SEEK_SET) < 0) return 0;
    Stream *s = calloc(1, sizeof(Stream));
    if (!s) return 0;
    jint meta[3];
    (*env)->GetIntArrayRegion(env, params, 0, 3, meta);
    s->info.samplerate = meta[0];
    s->info.channels = meta[1];
    s->info.format = meta[2];
    s->file = sf_open_fd(fd, write ? SFM_WRITE : SFM_READ, &s->info, SF_FALSE);
    if (!s->file || s->info.channels < 1 || s->info.channels > 2) {
        if (s->file) sf_close(s->file);
        free(s);
        return 0;
    }
    if (write) {
        sf_command(s->file, SFC_SET_CLIPPING, NULL, SF_TRUE);
        int kind = s->info.format & SF_FORMAT_TYPEMASK;
        if (kind == SF_FORMAT_OGG || kind == SF_FORMAT_FLAC)
            sf_command(s->file, kind == SF_FORMAT_OGG ? SFC_SET_VBR_ENCODING_QUALITY :
                       SFC_SET_COMPRESSION_LEVEL, &quality, sizeof(quality));
    }
    meta[0] = s->info.samplerate;
    meta[1] = s->info.channels;
    meta[2] = s->info.format;
    (*env)->SetIntArrayRegion(env, params, 0, 3, meta);
    return (jlong)(intptr_t)s;
}

JNIEXPORT jint JNICALL FN(transfer)(JNIEnv *env, jobject self, jlong ptr,
        jfloatArray pcm, jint count, jboolean write) {
    Stream *s = (Stream *)(intptr_t)ptr;
    if (!s || count < 1 || count > 2048 || (*env)->GetArrayLength(env, pcm) < count*2) return -1;
    float buf[4096];
    if (write) {
        (*env)->GetFloatArrayRegion(env, pcm, 0, count*2, buf);
        if (s->info.channels == 1)
            for (int i=0; i<count; i++) buf[i] = .5f*(buf[i*2]+buf[i*2+1]);
        return sf_writef_float(s->file, buf, count);
    }
    int n = (int)sf_readf_float(s->file, buf, count);
    if (n < 0 || n > count || sf_error(s->file)) return -1;
    (*env)->SetFloatArrayRegion(env, pcm, 0, n*s->info.channels, buf);
    return n;
}

JNIEXPORT jint JNICALL FN(closeSound)(JNIEnv *env, jobject self, jlong ptr) {
    Stream *s = (Stream *)(intptr_t)ptr;
    int result = sf_close(s->file);
    free(s);
    return result;
}
