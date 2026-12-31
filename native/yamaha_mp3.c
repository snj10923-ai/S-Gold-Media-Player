                                                                             
#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include "lame/lame.h"
#define JNI_FN(n) Java_ru_m65_player_r53beta_YamahaMp3Encoder_##n
static lame_t ctx(jlong p) { return (lame_t)(uintptr_t)p; }
static jbyteArray result(JNIEnv *e, unsigned char *b, int n) {
    if (n < 0) return NULL;
    jbyteArray a = (*e)->NewByteArray(e,n);
    if (a && n) (*e)->SetByteArrayRegion(e,a,0,n,(const jbyte*)b);
    return (*e)->ExceptionCheck(e) ? NULL : a;
}
JNIEXPORT jlong JNICALL JNI_FN(nOpen)(JNIEnv *e,jclass c) {
    (void)e; (void)c;
    lame_t g=lame_init(); if(!g)return 0;
    if(lame_set_num_channels(g,2)<0 || lame_set_mode(g,JOINT_STEREO)<0 ||
       lame_set_in_samplerate(g,32000)<0 || lame_set_out_samplerate(g,32000)<0 ||
       lame_set_VBR(g,vbr_off)<0 || lame_set_brate(g,256)<0 ||
       lame_set_quality(g,0)<0 || lame_set_bWriteVbrTag(g,1)<0 ||
       lame_set_scale(g,1.0f)<0 || lame_init_params(g)<0 ||
       lame_get_out_samplerate(g)!=32000 || lame_get_brate(g)!=256 ||
       lame_get_num_channels(g)!=2 || lame_get_mode(g)!=JOINT_STEREO ||
       lame_get_VBR(g)!=vbr_off){lame_close(g);return 0;}
    return (jlong)(uintptr_t)g;
}
JNIEXPORT jbyteArray JNICALL JNI_FN(nEncode)(JNIEnv *e,jclass c,jlong p,jbyteArray a) {
    (void)c; if(!p||!a)return NULL;
    jsize n=(*e)->GetArrayLength(e,a);
    if(n<=0||n>2560||n%4)return NULL;
    jbyte bytes[2560]; short pcm[1280]; unsigned char out[8192];
    (*e)->GetByteArrayRegion(e,a,0,n,bytes);
    if((*e)->ExceptionCheck(e))return NULL;
    for(int i=0;i<n/2;i++) { unsigned u=(uint8_t)bytes[2*i]|((unsigned)(uint8_t)bytes[2*i+1]<<8); pcm[i]=(short)(u<32768? (int)u : (int)u-65536); }
    int k=lame_encode_buffer_interleaved(ctx(p),pcm,n/4,out,sizeof(out));
    return result(e,out,k);
}
JNIEXPORT jbyteArray JNICALL JNI_FN(nFlush)(JNIEnv *e,jclass c,jlong p) {
    (void)c; if(!p)return NULL; unsigned char out[14400];
    return result(e,out,lame_encode_flush(ctx(p),out,sizeof(out)));
}
JNIEXPORT jbyteArray JNICALL JNI_FN(nTag)(JNIEnv *e,jclass c,jlong p) {
    (void)c; if(!p)return NULL; unsigned char out[2048];
    size_t n=lame_get_lametag_frame(ctx(p),out,sizeof(out));
    if(!n||n>sizeof(out))return NULL;
    return result(e,out,(int)n);
}
JNIEXPORT void JNICALL JNI_FN(nClose)(JNIEnv *e,jclass c,jlong p) {
    (void)e;(void)c;if(p)lame_close(ctx(p));
}
