                                                    
#include <jni.h>
#include <vector>
#include <mutex>
#include <stdexcept>
#include <limits>
#include "player.h"
#include "seek_playback.h"
#include "headset_volume.h"

                                                                                        
static m65::HeadsetVolume g_headset;
static std::mutex g_volume_mx;

extern "C" JNIEXPORT void JNICALL
Java_ru_m65_player_r53beta_MainActivity_nSetHeadsetVolume(JNIEnv*, jclass, jint level) {
    std::lock_guard<std::mutex> l(g_volume_mx);
    g_headset.set_level(level);
}

extern "C" JNIEXPORT jint JNICALL
Java_ru_m65_player_r53beta_MainActivity_nHeadsetGain(JNIEnv*, jclass) {
    std::lock_guard<std::mutex> l(g_volume_mx);
    return static_cast<jint>(g_headset.gain());
}

extern "C" JNIEXPORT void JNICALL
Java_ru_m65_player_r53beta_MainActivity_nHeadsetOutput(JNIEnv* env, jclass, jshortArray out, jint count) {
    std::lock_guard<std::mutex> l(g_volume_mx);
    if (!out || count <= 0 || count > env->GetArrayLength(out) || g_headset.gain()==65536) return;
    jshort* p = env->GetShortArrayElements(out, nullptr);
    if (!p) return;
    for (jint i=0;i<count;++i) p[i]=g_headset.output(p[i]);
    env->ReleaseShortArrayElements(out,p,0);
}

static m65::Player g_player;
static m65::SeekPlayback g_seek(g_player);
static std::mutex g_mx;
static bool g_init = false;

static std::vector<uint8_t> bytes(JNIEnv* env, jbyteArray a) {
    if (!a) throw std::invalid_argument("null input");
    jsize n = env->GetArrayLength(a);
    std::vector<uint8_t> v((size_t)n);
    if (n) env->GetByteArrayRegion(a, 0, n, (jbyte*)v.data());
    if (env->ExceptionCheck()) throw std::runtime_error("JNI input");
    return v;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_ru_m65_player_r53beta_MainActivity_nInit(JNIEnv* env, jclass, jbyteArray prog, jbyteArray data, jbyteArray pieces) {
    std::lock_guard<std::mutex> l(g_mx);
    g_init = false;
    g_seek.clear();
    g_player.set_execution_mode(m65::DspExecutionMode::Interpreter);
    try {
    auto p = bytes(env, prog), d = bytes(env, data), pb = bytes(env, pieces);
    if (p.empty() || d.empty() || pb.empty()) return false;
    std::vector<m65::FlashPiece> pcs; size_t o = 0;
    while (o + 8 <= pb.size()) {
        uint32_t off = pb[o] | pb[o+1] << 8 | pb[o+2] << 16 | (uint32_t)pb[o+3] << 24;
        uint32_t ln = pb[o+4] | pb[o+5] << 8 | pb[o+6] << 16 | (uint32_t)pb[o+7] << 24;
        o += 8;
        if (ln > pb.size() - o || ln > std::numeric_limits<size_t>::max() - off) return false;
        pcs.push_back({off, std::vector<uint8_t>(pb.begin() + o, pb.begin() + o + ln)});
        o += ln;
    }
    if (o != pb.size()) return false;
    g_init = g_player.init(p.data(), p.size(), d.data(), d.size(), pcs);
    return g_init;
    } catch (...) { return false; }
}

extern "C" JNIEXPORT jint JNICALL
Java_ru_m65_player_r53beta_MainActivity_nLoad(JNIEnv* env, jclass, jbyteArray midi) {
    std::lock_guard<std::mutex> l(g_mx);
    if (!g_init || !midi) return -2000;
    try {
        auto m = bytes(env, midi);
        if (m.empty()) return -2000;
        g_seek.clear();                                                         
        g_player.set_execution_mode(m65::DspExecutionMode::Interpreter);
        return g_player.load(m.data(), m.size());
    } catch (...) { return -2001; }
}

extern "C" JNIEXPORT jint JNICALL
Java_ru_m65_player_r53beta_MainActivity_nRender(JNIEnv* env, jclass, jshortArray out) {
    std::lock_guard<std::mutex> l(g_mx);
    if (!out) return -2001;
    try {
        jsize n = env->GetArrayLength(out);
                                                                            
                                                                                 
        std::vector<int16_t> buf((size_t)n);
        size_t k = g_seek.active()?g_seek.render(buf.data(), (size_t)n):g_player.render(buf.data(), (size_t)n);
        if(g_player.last_error()) return -2002;
        if (k) env->SetShortArrayRegion(out, 0, (jsize)k, buf.data());
        return (jint)k;
    } catch (...) { return -2001; }
}

extern "C" JNIEXPORT jint JNICALL
Java_ru_m65_player_r53beta_MainActivity_nLoadPlayback(JNIEnv* env, jclass, jbyteArray file, jboolean hybrid) {
    std::lock_guard<std::mutex> l(g_mx);
    if (!g_init || !file) return -2000;
    try { auto m = bytes(env,file); if(m.empty()) return -2000;
        g_player.set_execution_mode(hybrid == JNI_TRUE ? m65::DspExecutionMode::Hybrid : m65::DspExecutionMode::Interpreter);
        return g_seek.start(std::move(m)); }
    catch (...) { g_seek.clear(); return -2001; }
}
extern "C" JNIEXPORT jlong JNICALL
Java_ru_m65_player_r53beta_MainActivity_nJitHits(JNIEnv*, jclass) {
    std::lock_guard<std::mutex> l(g_mx);
    return static_cast<jlong>(m65::dsp_dynamic_hits());
}
extern "C" JNIEXPORT jboolean JNICALL
Java_ru_m65_player_r53beta_MainActivity_nHybridActive(JNIEnv*, jclass) {
    std::lock_guard<std::mutex> l(g_mx);
    return m65::dsp_hot_enabled() ? JNI_TRUE : JNI_FALSE;
}
extern "C" JNIEXPORT void JNICALL
Java_ru_m65_player_r53beta_MainActivity_nSeekEpoch(JNIEnv*, jclass, jlong epoch) {
    g_seek.invalidate(static_cast<uint64_t>(epoch));                      
}
extern "C" JNIEXPORT jlong JNICALL
Java_ru_m65_player_r53beta_MainActivity_nSeekSamples(JNIEnv*, jclass, jlong target, jlong epoch) {
    if(target<0) return -2;
    std::lock_guard<std::mutex> l(g_mx);
    try { return g_seek.seek(static_cast<uint64_t>(target),static_cast<uint64_t>(epoch)); }
    catch (...) { return -2; }
}
extern "C" JNIEXPORT void JNICALL
Java_ru_m65_player_r53beta_MainActivity_nClosePlayback(JNIEnv*, jclass) {
    std::lock_guard<std::mutex> l(g_mx);
    g_seek.clear();
}
extern "C" JNIEXPORT jlong JNICALL
Java_ru_m65_player_r53beta_MainActivity_nSeekCacheBytes(JNIEnv*, jclass) {
    std::lock_guard<std::mutex> l(g_mx);
    return static_cast<jlong>(g_seek.bytes());
}
extern "C" JNIEXPORT jint JNICALL
Java_ru_m65_player_r53beta_MainActivity_nSeekCacheCount(JNIEnv*, jclass) {
    std::lock_guard<std::mutex> l(g_mx);
    return static_cast<jint>(g_seek.count());
}

extern "C" JNIEXPORT jint JNICALL
Java_ru_m65_player_r53beta_MainActivity_nDurationMs(JNIEnv*, jclass) {
    std::lock_guard<std::mutex> l(g_mx);
    return g_player.duration_ms();
}

extern "C" JNIEXPORT jint JNICALL
Java_ru_m65_player_r53beta_MainActivity_nRate(JNIEnv*, jclass) {
    std::lock_guard<std::mutex> l(g_mx);
    return g_player.rate();
}

                                                                                             
extern "C" {
#include "lame/lame.h"
}
static lame_global_flags* g_lame = nullptr;
static std::mutex g_lmx;

extern "C" JNIEXPORT jboolean JNICALL
Java_ru_m65_player_r53beta_MainActivity_nMp3Begin(JNIEnv*, jclass, jint rate) {
    std::lock_guard<std::mutex> l(g_lmx);
    if (g_lame) { lame_close(g_lame); g_lame = nullptr; }
    g_lame = lame_init();
    if (!g_lame) return false;
    lame_set_num_channels(g_lame, 1);
    lame_set_mode(g_lame, MONO);
    lame_set_in_samplerate(g_lame, rate);
    lame_set_out_samplerate(g_lame, rate);                                                          
    lame_set_brate(g_lame, rate >= 32000 ? 160 : rate >= 16000 ? 96 : 48);
    lame_set_VBR(g_lame, vbr_off);
    lame_set_quality(g_lame, 2);
    lame_set_bWriteVbrTag(g_lame, 0);
    if (lame_init_params(g_lame) < 0) { lame_close(g_lame); g_lame = nullptr; return false; }
    return true;
}

                                                                         
                                                                                       
static void mp3_abort_locked() noexcept {
    if (g_lame) { lame_close(g_lame); g_lame = nullptr; }
}
extern "C" JNIEXPORT void JNICALL
Java_ru_m65_player_r53beta_MainActivity_nMp3Abort(JNIEnv*, jclass) {
    std::lock_guard<std::mutex> l(g_lmx);
    mp3_abort_locked();
}
extern "C" JNIEXPORT jbyteArray JNICALL
Java_ru_m65_player_r53beta_MainActivity_nMp3Encode(JNIEnv* env, jclass, jshortArray pcm, jint n) {
    std::lock_guard<std::mutex> l(g_lmx);
    if (!g_lame || !pcm || n < 0 || n > env->GetArrayLength(pcm) || n > (INT32_MAX-7200)/2) {
        mp3_abort_locked(); return nullptr;
    }
    try {
        std::vector<short> in((size_t)n);
        if (n) env->GetShortArrayRegion(pcm, 0, n, in.data());
        if (env->ExceptionCheck()) { mp3_abort_locked(); return nullptr; }
        std::vector<unsigned char> out((size_t)(1.25 * n + 7200));
        int k = lame_encode_buffer(g_lame, in.data(), in.data(), n, out.data(), (int)out.size());
        if (k < 0) { mp3_abort_locked(); return nullptr; }
        jbyteArray r = env->NewByteArray(k);
        if (!r) { mp3_abort_locked(); return nullptr; }
        if (k) env->SetByteArrayRegion(r, 0, k, (const jbyte*)out.data());
        if (env->ExceptionCheck()) { mp3_abort_locked(); return nullptr; }
        return r;
    } catch (...) { mp3_abort_locked(); return nullptr; }
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_ru_m65_player_r53beta_MainActivity_nMp3End(JNIEnv* env, jclass) {
    std::lock_guard<std::mutex> l(g_lmx);
    if (!g_lame) return nullptr;
    try {
        std::vector<unsigned char> out(7200 * 2);
        int k = lame_encode_flush(g_lame, out.data(), (int)out.size());
        mp3_abort_locked();
        if (k < 0) return nullptr;
        jbyteArray r = env->NewByteArray(k);
        if (!r) return nullptr;
        if (k) env->SetByteArrayRegion(r, 0, k, (const jbyte*)out.data());
        return env->ExceptionCheck() ? nullptr : r;
    } catch (...) { mp3_abort_locked(); return nullptr; }
}
