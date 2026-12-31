                                                                     
#include "midi_engine.h"
#include <cstring>
#include <stdexcept>
#include <cstdio>
#include <cstdlib>

namespace m65 {

static inline int32_t s16(uint32_t x) { x &= 0xFFFF; return (x & 0x8000) ? (int32_t)x - 0x10000 : (int32_t)x; }

MidiEngine::MidiEngine(const uint8_t* flash, size_t flash_len, const uint8_t* midi, size_t midi_len, unsigned threshold)
    : fl_(flash), fl_len_(flash_len), data_(midi, midi + midi_len), ram_(RAM_SIZE, 0), threshold_(threshold) {}

uint8_t MidiEngine::rb(uint32_t a) const {
    if (a >= DATA && a < DATA + 0x1000000u) {
        uint32_t o = a - DATA;
        return o < data_.size() ? data_[o] : 0;
    }
    if (a >= 0xA0000000u && a < 0xA0000000u + fl_len_) return fl_[a - 0xA0000000u];
    uint32_t o = a - RAM_BASE;
    if (a >= RAM_BASE && o < RAM_SIZE) return ram_[o];
    throw std::runtime_error("bad read address");
}
void MidiEngine::wb(uint32_t a, uint32_t v) {
    uint32_t o = a - RAM_BASE;
    if (a >= RAM_BASE && o < RAM_SIZE) { ram_[o] = (uint8_t)v; return; }
    throw std::runtime_error("bad write address");
}
void MidiEngine::udiv(uint32_t divisor, uint32_t dividend, uint32_t& q, uint32_t& r) {
    if (divisor == 0) throw std::runtime_error("div0");
    q = dividend / divisor; r = dividend % divisor;
}
uint32_t MidiEngine::ch(int c, uint32_t off) { return S + 24u * (uint32_t)c + off; }
uint32_t MidiEngine::vo(int i, uint32_t off) { return V + 20u * (uint32_t)i + off; }
bool MidiEngine::is_drum(int c) const {
    return (rb(CFG + 5) == 0 && c == 9) || (rb(CFG + 4) != 0 && c == 10);
}
bool MidiEngine::muted(int c) const { return rb(CFG + 9) != 0 && rb(CHEN + c) != 0; }

                                                         
uint32_t MidiEngine::f_adf24(int t, uint32_t& n) {
    uint32_t pa = pos_a(t);
    n = 1;
    uint32_t pos = rw(pa); ww(pa, pos + 1);
    uint32_t b = rb(DATA + pos);
    if (pos + 1 > rw(S + 8)) { n = 0; return 0; }
    uint32_t v = b & 127;
    while (b & 128) {
        uint32_t lr = v << 7;
        pos = rw(pa); ww(pa, pos + 1);
        b = rb(DATA + pos);
        if (pos + 1 > rw(S + 8)) { n = 0; return 0; }
        v = (b & 127) + lr;
        n++;
    }
    if (n <= 4) return v;
    if (rh(S + 14) == 1) return v;
    ww(S + 0x1D0 + 4 * t, 1);
    wb(CFG + 1, rb(CFG + 1) + 1);
    return 0;
}
int MidiEngine::f_b0740(int t) {
    uint32_t n; uint32_t v = f_adf24(t, n);
    if (n != 0) { uint32_t a = S + 0x150 + 4 * t; ww(a, rw(a) + v); return 0; }
    return -2;
}
uint8_t MidiEngine::rd_hdr() { uint32_t p = rw(S + 4); ww(S + 4, p + 1); return rb(DATA + p); }
int MidiEngine::f_ae180() {
    uint8_t sp[8]; for (int i = 0; i < 8; i++) sp[i] = rd_hdr();
    if (rw(S + 4) > rw(S + 8)) return -2;
    for (int i = 0; i < 8; i++) if (sp[i] != rb(MTHD + i)) return -4;
    uint32_t hi = rd_hdr(), lo = rd_hdr();
    if (rw(S + 4) > rw(S + 8)) return -2;
    uint32_t fmt = (hi << 8) | lo; wh(S + 12, fmt);
    if (fmt > 2) return -5;
    hi = rd_hdr(); lo = rd_hdr();
    if (rw(S + 4) > rw(S + 8)) return -2;
    uint32_t n = (hi << 8) | lo; wh(S + 14, n);
    if (n > 32) wh(S + 14, 32);
    hi = rd_hdr(); lo = rd_hdr();
    if (rw(S + 4) > rw(S + 8)) return -2;
    uint32_t div = (hi << 8) | lo; wh(S + 16, div);
    if (div & 0x8000) return -12;
    return 0;
}
int MidiEngine::f_adfd4() {
    uint32_t t = 0;
    while (rh(S + 14) > t) {
        ww(S + 0xCC + 4 * t, 0);
        uint8_t id[4]; for (int i = 0; i < 4; i++) id[i] = rd_hdr();
        if (rw(S + 4) > rw(S + 8)) return -2;
        while (memcmp(id, "MTrk", 4) != 0) {
            uint8_t l[4]; for (int i = 0; i < 4; i++) l[i] = rd_hdr();
            uint32_t ln = ((uint32_t)l[0] << 24) | ((uint32_t)l[1] << 16) | ((uint32_t)l[2] << 8) | l[3];
            uint32_t end = rw(S + 8);
            if (rw(S + 4) > end) return -2;
            ww(S + 4, rw(S + 4) + ln);
            if (rw(S + 4) > end) return -2;
            for (int i = 0; i < 4; i++) id[i] = rd_hdr();
            if (rw(S + 4) > end) return -2;
        }
        uint8_t l[4]; for (int i = 0; i < 4; i++) l[i] = rd_hdr();
        if (rw(S + 4) > rw(S + 8)) return -2;
        uint32_t ln = ((uint32_t)l[0] << 24) | ((uint32_t)l[1] << 16) | ((uint32_t)l[2] << 8) | l[3];
        ww(S + 0x4C + 4 * t, ln);
        ww(S + 0xCC + 4 * t, rw(S + 4));
        int r = f_b0740((int)t); if (r) return r;
        uint32_t p = rw(S + 4) + rw(S + 0x4C + 4 * t);
        ww(S + 4, p); ww(S + 0x3D4 + 4 * t, p);
        t = (t + 1) & 0xFFFF;
    }
    return 0;
}
void MidiEngine::f_b0778() {
    wb(V, 40);
    for (int i = 0; rb(V) > i; i++) {
        wb(vo(i, 7), 0); wb(vo(i, 5), 0); wb(vo(i, 6), 0); ww(vo(i, 0xC), 0); ww(vo(i, 0x10), 0); wb(vo(i, 9), 0); wb(vo(i, 4), 0);
    }
}
void MidiEngine::chan_defaults(int c) {
    wb(ch(c, 0x252), 100); wb(ch(c, 0x253), 100); wb(ch(c, 0x254), 127); wb(ch(c, 0x251), 0);
    ww(ch(c, 0x258), 2); wb(ch(c, 0x25C), 0); wb(ch(c, 0x25D), 64); wb(ch(c, 0x25E), 127); wb(ch(c, 0x25F), 127);
    wb(ch(c, 0x260), 0); wb(ch(c, 0x261), 0); wb(ch(c, 0x262), 255); wb(ch(c, 0x263), 0);
}
int MidiEngine::f_ae29c(uint32_t bankp, uint32_t length, unsigned thr) {
    if (bankp == 0) return -3;
    ww(CFG + 0x14, bankp);
    if (length > 256u * 1024u) return -11;
    wh(CFG + 12, thr);
    wb(CFG + 4, 0); wb(CFG + 5, 0); wb(CFG + 6, 0); wb(CFG + 7, 0); wb(CFG + 1, 0); wb(CFG + 8, 0);
    ww(S + 4, 0); ww(S + 8, length); ww(S, DATA); ww(S + 0x14, 0); wh(S + 14, 0); ww(S + 0x20, 0); ww(S + 0x24, 0);
    ww(S + 0x14C, 0); ww(S + 0x28, 500000);
    ww(S + 0x18, 500000u * rh(S + 16));
    ww(S + 0x1C, 5000);
    f_b0778();
    for (int t = 0; t < 32; t++) { ww(S + 0x150 + 4 * t, 0); ww(S + 0xCC + 4 * t, 0); ww(S + 0x1D0 + 4 * t, 0); wb(S + 0x2C + t, 0); }
    for (int c = 0; c < 16; c++) { chan_defaults(c); wb(ch(c, 0x264), 0); wb(MODC + c, 0); }
    wb(S + 0x3D0, 127);
    int r = f_ae180(); if (r) return r;
    r = f_adfd4(); if (r) return r;
    wb(BUF, 0); wb(CFG, 0); wb(CFG + 2, 0); wb(CFG + 3, 0);
    wh(QC + 112, 0); wh(QC + 114, 0); ww(QF + 0x778, 0); wh(QC + 116, 0);
    wb(CFG + 9, 0); wb(CFG + 10, 0); wh(CFG + 16, 0);
    return 0;
}

                                           
int MidiEngine::f_aea98(int i, int c, int note) {
    wb(vo(i, 7), 1); wb(vo(i, 9), 0); wb(vo(i, 4), c); wb(vo(i, 5), rb(ch(c, 0x251))); wb(vo(i, 6), note);
    ww(vo(i, 0xC), rw(S + 0x14)); ww(vo(i, 0x10), 0); ww(vo(i, 0x14), 0);
    return i;
}
void MidiEngine::f_b07c4(int i) { wb(vo(i, 7), 0); ww(vo(i, 0x10), rw(S + 0x14)); wb(vo(i, 9), 0); }
int MidiEngine::f_aeedc(int c, int note) {
    int n = rb(V);
    for (int i = 0; i < n; i++)
        if (rb(vo(i, 7)) == 1 && rb(vo(i, 4)) == c && rb(vo(i, 6)) == note) return i;
    return 255;
}
int MidiEngine::f_ae7fc(int c, int start, int& note) {
    int n = rb(V);
    for (int i = start; n > i; i++)
        if (rb(vo(i, 7)) == 1 && rb(vo(i, 4)) == c) { note = rb(vo(i, 6)); return i; }
    return 255;
}
int MidiEngine::f_aeae4(int c, int note) {
    uint32_t now = rw(S + 0x14);
    int n = rb(V);
    int r12 = 255;
    if (is_drum(c)) {
        int r8 = -1, r9 = -1;
        if (note == 73) { r8 = 74; r9 = 0; }
        else if (note > 73) {
            switch (note) { case 74: r8 = 73; break; case 78: r8 = 79; break; case 79: r8 = 78; break; case 80: r8 = 81; break;
                            case 81: r8 = 80; break; case 86: r8 = 87; break; case 87: r8 = 86; break; default: break; }
            if (r8 >= 0) r9 = 0;
        } else if (note == 44) { r8 = 42; r9 = 46; }
        else if (note > 44) {
            if (note == 46) { r8 = 42; r9 = 44; } else if (note == 71) { r8 = 72; r9 = 0; } else if (note == 72) { r8 = 71; r9 = 0; }
        } else {
            if (note == 28) { r8 = 29; r9 = 0; } else if (note == 29) { r8 = 28; r9 = 0; } else if (note == 42) { r8 = 44; r9 = 46; }
        }
        if (r8 >= 0) {
            for (int i = 0; i < n; i++)
                if (rb(vo(i, 4)) == c) { int vn = rb(vo(i, 6)); if (vn == r8 || vn == r9) { f_aea98(i, c, note); return i; } }
        }
    }
    for (int i = 0; i < n; i++)
        if (rb(vo(i, 4)) == c && rb(vo(i, 6)) == note) { f_aea98(i, c, note); return i; }
    uint32_t r6 = now;
    for (int i = 0; i < n; i++) {
        if (rb(vo(i, 7)) == 0) {
            if (now == 0) { r12 = i; break; }
            uint32_t tr = rw(vo(i, 0x10));
            if (tr < r6) { r6 = tr; r12 = i; }
        }
    }
    if (r12 == 255) {
        if (rb(CFG + 9) == 0) {
            uint32_t r3 = rw(vo(0, 0xC));
            if (r3 != now) r12 = 0;
            for (int i = 1; i < n; i++) { uint32_t t = rw(vo(i, 0xC)); if (t < r3) { r12 = i; r3 = t; } }
        } else {
            r12 = steal_mip(c, n, now);
        }
        if (r12 == 255) return 255;
    }
    f_aea98(r12, c, note);
    return r12;
}
int MidiEngine::steal_mip(int c, int n, uint32_t now) {
    int r12 = 1;
    int r6 = rh(CFG + 14);
    int r5 = 0, r3 = 0; bool found = false;
    while (r12 <= r6) {
        r5 = rb(PRIO + 2 * (uint32_t)(r6 - r12));
        if (rb(CHEN + r5) == 0) {
            r3 = 0;
            while (n > r3) { if (rb(vo(r3, 4)) == r5) { found = true; break; } r3 = (r3 + 1) & 255; }
            if (found) break;
        }
        r12 = (r12 + 1) & 255;
    }
    if (r5 == c) return 255;
    if (rb(PRIO + 2 * c + 1) > rb(PRIO + 2 * r5 + 1)) return 255;
    uint32_t t6 = rw(vo(r3, 0xC));
    int res = (t6 != now) ? r3 : 255;
    while (n > r3) {
        uint32_t t = rw(vo(r3, 0xC));
        if (t < t6 && rb(vo(r3, 4)) == r5) { t6 = t; res = r3; }
        r3 = (r3 + 1) & 255;
    }
    return res;
}

                                                    
uint32_t MidiEngine::f_ae604(int note, int c) {
    uint32_t prog = rb(ch(c, 0x251));
    uint32_t r12 = prog * 6;
    uint32_t base = bank();
    uint32_t r2 = 0;
    for (int j = 0; j < 6; j++) {
        r2 = rh(base + 2 * (r12 + j));
        uint32_t lr = rh(base + 2 * r2);
        uint32_t keymax = (lr << 17) >> 25;
        if ((uint32_t)note <= keymax) break;
    }
    uint32_t rec = base + 2 * r2;
    uint32_t typ = rh(rec + 2) >> 13;
    if (typ == 2 || typ == 3) {
        uint32_t val = ((rh(rec + 4) >> 1) & 0x78) | (rh(rec + 12) & 7);
        if (val >= rh(CFG + 12)) r2 = rh(base + 2 * r12 + 10);
    }
    return r2;
}
unsigned MidiEngine::vol(unsigned chv_, unsigned vel) {
    int32_t x = s16(chv_) * s16(vel);
    uint32_t idx, rem; udiv(127, (uint32_t)(x + 126), idx, rem);
    return idx < 127 ? rb(VOLTAB + idx) : 31;
}
int MidiEngine::f_ae854(int c, int v, int note, int vel, uint32_t buf) {
    uint32_t cnt = rb(buf);
    uint32_t w = buf + 2 * cnt + 2;
    bool drum = is_drum(c);
    uint32_t base = bank();
    uint32_t r9;
    if (drum) {
        if (note < 27 || note > 87) { wb(vo(v, 7), 0); wb(vo(v, 9), 0); return 0; }
        uint32_t e = base + 2 * (768 + 6 * (uint32_t)note);
        r9 = rh(e);
        uint32_t rec = base + 2 * r9;
        uint32_t typ = rh(rec + 2) >> 13;
        if (typ == 2 || typ == 3) {
            uint32_t val = ((rh(rec + 4) >> 1) & 0x78) | (rh(rec + 12) & 7);
            if (val >= rh(CFG + 12)) r9 = rh(e + 10);
        }
    } else {
        if (rb(ch(c, 0x251)) > 127) return -10;
        r9 = f_ae604(note, c);
    }
    cnt = rb(buf);
    if (cnt + 8 > 64) return 2;
    wb(CFG, cnt); wb(buf, cnt + 8);
    wh(w, 0x1401 | (((uint32_t)v << 2) & 0xFC));
    unsigned Vv = vol(rb(ch(c, 0x252)), (unsigned)vel);
    wb(vo(v, 8), (uint32_t)vel);
    uint32_t rec = base + 2 * r9;
    wh(w + 2, rh(rec + 2) | ((Vv << 8) & 0x1F00));
    if (drum) note = rh(rec) & 255;
    uint32_t q, r; udiv(12, (uint32_t)note, q, r);
    uint32_t p = ((rw(PITCHTAB + 4 * r) & 0xFFFF) << 6) & 0xFFFFFFC0u;
    uint32_t o = note >= 12 ? ((q - 1) & 0xFFFF) : 0;
    wh(w + 4, p | ((o << 2) & 60));
    for (int k = 0; k < 5; k++) wh(w + 6 + 2 * k, rh(rec + 4 + 2 * k));
    wb(ch(c, 0x262), 255); wb(ch(c, 0x264), 0);
    return 0;
}
int MidiEngine::f_aee58(int c, int v, uint32_t buf) {
    uint32_t cnt = rb(buf), w = buf + 2 * cnt + 2;
    if (is_drum(c)) return 0;
    if (rb(V) <= (uint32_t)v) return -10;
    if (cnt + 1 > 64) return 2;
    wb(CFG, cnt); wb(buf, cnt + 1);
    wh(w, 0x401 | (((uint32_t)v << 2) & 0xFC));
    return 0;
}
int MidiEngine::f_b07ec(int c, int v, uint32_t buf) {
    uint32_t cnt = rb(buf), w = buf + 2 * cnt + 2;
    if (is_drum(c)) return 0;
    if (rb(V) <= (uint32_t)v) return -10;
    if (cnt + 1 > 64) return 2;
    wb(CFG, cnt); wb(buf, cnt + 1);
    wh(w, 0x4401 | (((uint32_t)v << 2) & 0xFC));
    return 0;
}
void MidiEngine::f_ae448(int c, uint32_t rec, uint32_t out) {
    uint32_t typ = rh(rec + 2) >> 13;
    uint32_t m = rb(ch(c, 0x262));
    uint32_t val;
    if (typ == 0 || typ == 2) val = (rh(rec + 12) >> 13) | (m << 4);
    else if (typ == 1) val = m | (m << 4);
    else if (typ == 3) val = m;
    else return;
    wh(out, val);
}
void MidiEngine::f_ae4a0(int c, int note, uint32_t& mant, uint32_t& oct) {
    uint32_t rng = rw(ch(c, 0x258));
    int32_t b = s16(((rb(ch(c, 0x25C)) & 127) | (rb(ch(c, 0x25D)) << 7)) - 8192);
    uint32_t q, r; udiv(12, (uint32_t)note, q, r);
    uint32_t r6 = rw(PITCHTAB + 4 * r);
    if (b == 0) { mant = r6 & 0xFFFF; oct = (q - 1) & 0xFFFF; return; }
    int32_t x = b * 125;
    uint32_t ux = b >= 0 ? (uint32_t)(4096 + ((uint32_t)x << 3)) : (uint32_t)(4096 - ((uint32_t)x << 3));
    ux >>= 13;
    ux = rng * ux;
    uint32_t u, rem; udiv(12, ux + 6, u, rem);
    uint32_t oq, orem; udiv(1000, u, oq, orem);
    uint32_t t2 = rh(OCTTAB + 2 * orem);
    uint32_t r0 = oq < 32 ? (1u << oq) : 0;
    uint32_t r11 = r0 * t2;
    uint32_t o = note >= 12 ? ((q - 1) & 0xFFFF) : 0;
    uint32_t r1 = 1000u * r6;
    if (b < 0) {
        r1 = 1000u * r1;
        udiv(r11, r1, r0, rem);
        uint32_t lim = (125u * rw(PITCHTAB)) << 3;
        while (r0 < lim) { if (o != 0) o = (o - 1) & 0xFFFF; r0 <<= 1; }
    } else {
        udiv(1000, r1, r0, rem);
        r0 = r11 * r0;
        uint32_t lim = (125u * rw(PITCHTAB + 0x30)) << 3;
        while (r0 > lim) { if (o < 7) o = (o + 1) & 0xFFFF; r0 = (r0 + 1) >> 1; }
    }
    uint32_t m2; udiv(1000, r0 + 500, m2, rem);
    mant = m2 & 0xFFFF; oct = o & 0xFFFF;
}
uint16_t MidiEngine::w2(uint32_t rec) {
    uint32_t x = rh(rec + 4), y = rh(rec + 14);
    return (uint16_t)((x & 0xF0) | (x >> 12) | ((y >> 4) & 0xF00) | ((y << 8) & 0xF000));
}
int MidiEngine::f_ae6a0(int c, int v, int note, int msb, int lsb, uint32_t buf) {
    uint32_t rec = bank() + 2 * f_ae604(note, c);
    uint32_t cnt = rb(buf), w = buf + 2 * cnt + 2;
    if (rb(V) <= (uint32_t)v) return -10;
    if (cnt + 4 > 64) return 2;
    wb(CFG, cnt); wb(buf, cnt + 4);
    wh(w, 0x3401 | (((uint32_t)v << 2) & 0xFC));
    wb(ch(c, 0x25C), (uint32_t)lsb); wb(ch(c, 0x25D), (uint32_t)msb);
    uint32_t mant, octv; f_ae4a0(c, rb(vo(v, 6)), mant, octv);
    uint32_t p = ((mant << 6) & 0xFFFFFFC0u) | ((octv << 2) & 60) | (((uint32_t)rh(rec + 2) << 26) >> 30);
    wh(w + 2, p & 0xFFFF);
    wh(w + 4, w2(rec));
    f_ae448(c, rec, w + 6);
    return 0;
}
int MidiEngine::f_af3a8(int c, int v, int note, int val, uint32_t buf) {
    uint32_t rec = bank() + 2 * f_ae604(note, c);
    uint32_t cnt = rb(buf), w = buf + 2 * cnt + 2;
    if (is_drum(c)) return 0;
    if (rb(V) <= (uint32_t)v) return -10;
    if (cnt + 4 > 64) return 2;
    wb(CFG, cnt); wb(buf, cnt + 4);
    wh(w, 0x3401 | (((uint32_t)v << 2) & 0xFC));
    uint32_t q, r; udiv(12, (uint32_t)note, q, r);
    uint32_t p = ((rw(PITCHTAB + 4 * r) << 6) & 0xFFFFFFC0u) | (((q - 1) << 2) & 60);
    p |= ((uint32_t)rh(rec + 2) << 26) >> 30;
    wh(w + 2, p & 0xFFFF);
    wh(w + 4, w2(rec));
    int m = val & 127;
    int cls = m <= 25 ? 0 : m <= 50 ? 1 : m <= 75 ? 2 : m <= 100 ? 3 : 4;
    wb(ch(c, 0x262), (uint32_t)cls);
    f_ae448(c, rec, w + 6);
    return 0;
}
int MidiEngine::f_af51c(int c, int v, int note, uint32_t buf) {
    uint32_t cnt = rb(buf), w = buf + 2 * cnt + 2;
    uint32_t rec = bank() + 2 * f_ae604(note, c);
    if (rb(V) <= (uint32_t)v) return -10;
    cnt = rb(buf);
    if (cnt + 2 > 64) return 2;
    wb(CFG, cnt); wb(buf, cnt + 2);
    wh(w, 0x2401 | (((uint32_t)v << 2) & 0xFC));
    unsigned Vv = vol(rb(ch(c, 0x252)), rb(vo(v, 8)));
    uint32_t x = ((Vv << 8) & 0x1F00) | 1;
    x |= (rh(rec + 2) >> 13) << 13;
    wh(w + 2, x & 0xFFFF);
    return 0;
}

                                                   
int MidiEngine::f_aef30(int status, int t, uint32_t buf) {
    int hi = status & 0xF0, c = status & 15;
    uint32_t pa = pos_a(t), ea = end_a(t);
    auto skip = [&](uint32_t n) { ww(pa, rw(pa) + n); return 0; };
    if (hi == 0xC0) {
        if (c == 10) wb(CFG + 4, rb(CFG + 6)); else if (c == 9) wb(CFG + 5, rb(CFG + 7));
        if (muted(c)) return skip(1);
        uint32_t p = rw(pa); ww(pa, p + 1);
        uint32_t prog = rb(DATA + p);
        if (p + 1 > rw(ea)) return -2;
        if (prog > 127) return -8;
        wb(ch(c, 0x251), prog);
        return 0;
    }
    if (hi > 0xC0) {
        if (hi == 0xD0) { uint32_t p = rw(pa) + 1; ww(pa, p); return p <= rw(ea) ? 0 : -2; }
        if (hi != 0xE0) return 0;
        if (muted(c)) return skip(2);
        uint32_t p = rw(pa);
        int lsb = rb(DATA + p), msb = rb(DATA + p + 1);
        ww(pa, p + 2);
        if (p + 2 > rw(ea)) return -2;
        if (is_drum(c)) return 0;
        for (;;) {
            int note = 0;
            int idx = f_ae7fc(c, rb(CFG + 8), note);
            wb(CFG + 8, (uint32_t)idx);
            if (idx == 255) { wb(CFG + 8, 0); return 0; }
            int r = f_ae6a0(c, idx, note, msb, lsb, buf);
            if (r == 2) { ww(pa, rw(pa) - 2); return 2; }
            if (r != 0) return r;
            wb(CFG + 8, rb(CFG + 8) + 1);
        }
    }
    if (hi == 0xA0) { uint32_t p = rw(pa) + 2; ww(pa, p); return p <= rw(ea) ? 0 : -2; }
    if (hi != 0x80 && hi != 0x90) return 0;
    if (muted(c)) return skip(2);
    uint32_t p = rw(pa);
    int note = rb(DATA + p), vel = rb(DATA + p + 1);
    ww(pa, p + 2);
    if (p + 2 > rw(ea)) return -2;
    if (hi == 0x90 && vel != 0) {
        int r = f_aeae4(c, note);
        if (r < 0) return r;
        int v = r & 255;
        if (v == 255) return 0;
        r = f_ae854(c, v, note, vel, buf);
        if (r == 2) { ww(pa, rw(pa) - 2); return 2; }
        return r;
    }
    int v = f_aeedc(c, note);
    if (v == 255) return 0;
    if (rb(ch(c, 0x263)) != 0) { wb(vo(v, 9), 1); return 0; }
    int r = f_aee58(c, v, buf);
    if (r == 2) { ww(pa, rw(pa) - 2); return 2; }
    if (r != 0) return r;
    f_b07c4(v);
    return 0;
}
int MidiEngine::f_af2d8(int c, int t, uint32_t buf) {
    for (;;) {
        int i = rb(CFG + 8), n = rb(V), found = 255;
        for (; n > i; i++)
            if (rb(vo(i, 7)) == 1 && rb(vo(i, 4)) == c && rb(vo(i, 9)) == 1) { found = i; break; }
        wb(CFG + 8, (uint32_t)found);
        if (found == 255) break;
        int r = f_aee58(c, found, buf);
        if (r == 2) { uint32_t pa = pos_a(t); ww(pa, rw(pa) - 2); return 2; }
        if (r != 0) return r;
        f_b07c4(rb(CFG + 8));
        wb(CFG + 8, rb(CFG + 8) + 1);
    }
    wb(CFG + 8, 0);
    wb(ch(c, 0x263), 0);
    return 0;
}
unsigned MidiEngine::chv(int c) {
    uint32_t a, b, rem;
    udiv(127, (uint32_t)(s16(rb(ch(c, 0x253))) * s16(rb(ch(c, 0x254)))), a, rem);
    udiv(127, a * rb(S + 0x3D0), b, rem);
    return b;
}
int MidiEngine::f_af5fc(int status, int t, uint32_t buf) {
    uint32_t pa = pos_a(t);
    uint32_t p = rw(pa);
    int cc = rb(DATA + p), val = rb(DATA + p + 1) & 127;
    ww(pa, p + 2);
    if (p + 2 > rw(end_a(t))) return -2;
    int c = status & 15;
    auto rewind = [&]() { ww(pa, rw(pa) - 2); return 2; };
    switch (cc) {
    case 98: wb(ch(c, 0x25F), 127); return 0;
    case 99: wb(ch(c, 0x25E), 127); return 0;
    case 100: wb(ch(c, 0x25F), (uint32_t)val); return 0;
    case 101: wb(ch(c, 0x25E), (uint32_t)val); return 0;
    case 6:
        if (rb(ch(c, 0x25E)) == 127 && rb(ch(c, 0x25F)) == 127) return 0;
        wb(ch(c, 0x260), (uint32_t)val);
        if (rb(ch(c, 0x25E)) == 0 && rb(ch(c, 0x25F)) == 0) ww(ch(c, 0x258), (uint32_t)val);
        return 0;
    case 38:
        if (rb(ch(c, 0x25E)) == 127 && rb(ch(c, 0x25F)) == 127) return 0;
        wb(ch(c, 0x261), (uint32_t)val);
        if (rb(ch(c, 0x25E)) == 0 && rb(ch(c, 0x25F)) == 0) ww(ch(c, 0x258), rb(ch(c, 0x260)));
        return 0;
    case 7: case 11: {
        if (cc == 7) wb(ch(c, 0x253), (uint32_t)val); else wb(ch(c, 0x254), (uint32_t)val);
        wb(ch(c, 0x252), chv(c));
        for (;;) {
            int note = 0; int idx = f_ae7fc(c, rb(CFG + 8), note);
            wb(CFG + 8, (uint32_t)idx);
            if (idx == 255) break;
            int r = f_af51c(c, idx, note, buf);
            if (r == 2) return rewind();
            if (r != 0) return r;
            wb(CFG + 8, rb(CFG + 8) + 1);
        }
        wb(CFG + 8, 0); return 0; }
    case 1: {
        if (rb(ch(c, 0x264)) >= 1) { wb(ch(c, 0x264), 2); wb(ch(c, 0x265), (uint32_t)val); return 0; }
        wb(ch(c, 0x264), 1);
        wb(MODC + c, 0);
        for (;;) {
            int note = 0; int idx = f_ae7fc(c, rb(CFG + 8), note);
            wb(CFG + 8, (uint32_t)idx);
            if (idx == 255) break;
            int r = f_af3a8(c, idx, note, val, buf);
            if (r == 2) { wb(ch(c, 0x264), 0); return rewind(); }
            if (r != 0) return r;
            wb(CFG + 8, rb(CFG + 8) + 1);
        }
        wb(CFG + 8, 0); return 0; }
    case 64: {
        if (val < 64) return f_af2d8(c, t, buf);
        wb(ch(c, 0x263), 1);
        if (rb(ch(c, 0x251)) >= 9) return 0;
        for (;;) {
            int i = rb(CFG + 8), n = rb(V), found = 255;
            for (; n > i; i++) if (rb(vo(i, 7)) == 0 && rb(vo(i, 4)) == c) { found = i; break; }
            wb(CFG + 8, (uint32_t)found);
            if (found == 255) break;
            int r = f_b07ec(c, found, buf);
            if (r == 2) return rewind();
            if (r != 0) return r;
            wb(CFG + 8, rb(CFG + 8) + 1);
        }
        wb(CFG + 8, 0); return 0; }
    case 120: {
        for (;;) {
            int i = rb(CFG + 8), n = rb(V), found = 255;
            for (; n > i; i++) if (rb(vo(i, 4)) == c) { found = i; break; }
            wb(CFG + 8, (uint32_t)found);
            if (found == 255) break;
            int note = rb(vo(found, 6));
            int r = f_ae854(c, found, note, 0, buf);
            if (r == 2) return rewind();
            if (r != 0) return r;
            f_b07c4(rb(CFG + 8));
            wb(CFG + 8, rb(CFG + 8) + 1);
        }
        wb(CFG + 8, 0); return 0; }
    case 121: {
        ww(ch(c, 0x258), 2); wb(ch(c, 0x25C), 0); wb(ch(c, 0x25D), 64); wb(ch(c, 0x262), 255); wb(ch(c, 0x254), 127);
        uint32_t a, rem; udiv(127, (uint32_t)(s16(rb(ch(c, 0x253))) * s16(rb(S + 0x3D0))), a, rem);
        wb(ch(c, 0x252), a);
        wb(ch(c, 0x25E), 127); wb(ch(c, 0x25F), 127);
        return f_af2d8(c, t, buf); }
    case 123: {
        for (;;) {
            int note = 0; int idx = f_ae7fc(c, rb(CFG + 8), note);
            wb(CFG + 8, (uint32_t)idx);
            if (idx == 255) break;
            int r = f_aee58(c, idx, buf);
            if (r == 2) return rewind();
            if (r != 0) return r;
            f_b07c4(rb(CFG + 8));
            wb(CFG + 8, rb(CFG + 8) + 1);
        }
        wb(CFG + 8, 0); return 0; }
    case 0:
        if (c == 10) { if (val == 120) wb(CFG + 6, 1); else if (val == 121) wb(CFG + 6, 0); }
        else if (c == 9) { if (val == 120) wb(CFG + 7, 0); else if (val == 121) wb(CFG + 7, 1); }
        return 0;
    default: return 0;
    }
}

                                                          
int MidiEngine::f_afef8(int t) {
    uint32_t tick = rw(S + 0x150 + 4 * t);
    uint64_t d = (uint64_t)(int64_t)((int64_t)tick - (int64_t)rw(S + 0x24));
    uint64_t prod = d * (uint64_t)rw(S + 0x28);
    uint32_t div = rh(S + 16);
    if (div == 0) throw std::runtime_error("div0");
    uint64_t q = prod / div;
    if (q > 0xFFFFFFFFull) return -4;
    if (q > (uint64_t)(0xFFFFFFFFu - rw(S + 0x20))) return -4;
    uint32_t r = (uint32_t)q + rw(S + 0x20);
    ww(S + 0x14C, r); ww(S + 0x20, r); ww(S + 0x24, tick);
    return 0;
}
int MidiEngine::f_affc0(int t) {
    uint32_t pa = pos_a(t), ea = end_a(t);
    uint32_t p = rw(pa); ww(pa, p + 1);
    int typ = rb(DATA + p);
    uint32_t end = rw(ea);
    uint32_t p1 = p + 1;
    if (p1 > end) return -2;
    auto setpos = [&](uint32_t x) { ww(pa, x); return x <= rw(ea) ? 0 : -2; };
    switch (typ) {
    case 0x51: {
        uint32_t word = rb(DATA + p1 + 3) | (rb(DATA + p1 + 2) << 8) | (rb(DATA + p1 + 1) << 16) | ((uint32_t)rb(DATA + p1) << 24);
        int r = f_afef8(t); if (r != 0) return r;
        ww(S + 0x28, word & 0x00FFFFFF);
        return setpos(rw(pa) + 4); }
    case 0x00: case 0x20: { uint32_t ln = rb(DATA + p1); return setpos(p1 + 1 + ln); }
    case 0x21: return setpos(p1 + 2);
    case 0x2F:
        ww(pa, p1 + 1);
        wb(CFG + 1, rb(CFG + 1) + 1);
        ww(S + 0x1D0 + 4 * t, 1);
        return p1 + 1 <= end ? 255 : -2;
    case 0x54: return setpos(p1 + 6);
    case 0x58: return setpos(p1 + 5);
    case 0x59: return setpos(p1 + 3);
    default: { uint32_t n; uint32_t v = f_adf24(t, n); return setpos(rw(pa) + v); }
    }
}
int MidiEngine::f_b0870(int status, int t) {
    uint32_t pa = pos_a(t), ea = end_a(t);
    int k = status - 241;
    if (k == 0 || k == 2) { uint32_t x = rw(pa) + 1; ww(pa, x); return x <= rw(ea) ? 0 : -2; }
    if (k == 1) { uint32_t x = rw(pa) + 2; ww(pa, x); return x <= rw(ea) ? 0 : -2; }
    if (k == 6) { uint32_t n; uint32_t v = f_adf24(t, n); ww(pa, rw(pa) + v); return 0; }
    return 0;
}
int MidiEngine::f_b0924() {
    int n = rh(CFG + 14);
    if (n > 16) return -13;
    for (int i = 1; i < n; i++) if (rb(MIP + 2 * i + 1) < rb(MIP + 2 * i - 1)) return -14;
    for (int i = 0; i < 16; i++) { wb(CHEN + i, 1); wb(PRIO + 2 * i, rb(MIP + 2 * i)); wb(PRIO + 2 * i + 1, rb(MIP + 2 * i + 1)); }
    for (int i = 0; i < n; i++) if (rb(PRIO + 2 * i + 1) <= 40) wb(CHEN + rb(PRIO + 2 * i), 0);
    return 0;
}
int MidiEngine::f_afb64(int t, uint32_t ln, uint32_t nb, uint32_t buf) {
    uint32_t pa = pos_a(t);
    uint32_t p = rw(pa);
    uint32_t b1 = rb(DATA + p + 2), b2 = rb(DATA + p + 3);
    ww(pa, p + 4);
    uint32_t x = b1 | (b2 << 8);
    if (x == 0x109 || x == 0x309) {
        int r4 = rb(CFG + 8);
        while (rb(V) > r4) {
            if (rb(vo(r4, 7)) != 0) {
                int c = rb(vo(r4, 4)), note = rb(vo(r4, 6));
                int r = f_ae854(c, rb(CFG + 8), note, 0, buf);
                if (r == 2) { ww(pa, rw(pa) - (nb + 5)); return 2; }
                if (r != 0) return r;
                f_b07c4(rb(CFG + 8));
                wb(CFG + 8, rb(CFG + 8) + 1);
            }
            r4++;
        }
        wb(CFG + 8, 0);
        for (int c = 0; c < 16; c++) chan_defaults(c);
        wb(S + 0x3D0, 127);
        wb(CFG + 4, 0); wb(CFG + 6, 0); wb(CFG + 5, 0); wb(CFG + 7, 0);
    }
    if (ln >= 4) { ww(pa, rw(pa) + ln - 4); return 0; }
    return -10;
}
int MidiEngine::f_afce0(int t, uint32_t ln, uint32_t nb, uint32_t buf) {
    uint32_t pa = pos_a(t);
    uint32_t p = rw(pa);
    uint32_t b1 = rb(DATA + p + 2), b2 = rb(DATA + p + 3);
    ww(pa, p + 4);
    uint32_t x = b1 | (b2 << 8);
    if (x == 0x10B) {
        uint32_t r5 = ln - 4;
        uint32_t nw = (rh(CFG + 16) + (r5 >> 1)) & 0xFFFF;
        wh(CFG + 16, nw);
        uint32_t i = rb(CFG + 10);
        while (i < nw) {
            uint32_t q = rw(pa); ww(pa, q + 1); wb(MIP + 2 * i, rb(DATA + q));
            q = rw(pa); ww(pa, q + 1); wb(MIP + 2 * i + 1, rb(DATA + q));
            i = (i + 1) & 255;
        }
        wb(CFG + 10, i);
        if ((r5 & 1) == 0) return 0;
        uint32_t q = rw(pa); ww(pa, q + 1);
        if (rb(DATA + q) != 0xF7) return -10;
        wb(CFG + 9, 1); wb(CFG + 10, 0); wh(CFG + 14, nw); wh(CFG + 16, 0);
        return f_b0924();
    }
    if (x != 0x104) { ww(pa, rw(pa) + ln - 3); return 0; }
    uint32_t q = rw(pa) + 1;
    ww(pa, q + 1);
    wb(S + 0x3D0, rb(DATA + q));
    int i = rb(CFG + 8);
    while (rb(V) > i) {
        int c = rb(vo(i, 4));
        wb(ch(c, 0x252), chv(c));
        if (rb(vo(i, 7)) != 0) {
            int r = f_af51c(c, i, rb(vo(i, 6)), buf);
            if (r == 2) { wb(CFG + 8, (uint32_t)i); ww(pa, rw(pa) - (nb + 7)); return 2; }
            if (r != 0) return r;
        }
        i = (i + 1) & 255;
    }
    wb(CFG + 8, 0);
    if (ln >= 6) { ww(pa, rw(pa) + ln - 6); return 0; }
    return -10;
}
int MidiEngine::f_b09f8(int t, uint32_t buf) {
    uint32_t n; uint32_t v = f_adf24(t, n);
    uint32_t pa = pos_a(t);
    int b = rb(DATA + rw(pa));
    if (b == 0x7F) return f_afce0(t, v, n, buf);
    if (b == 0x7E) return f_afb64(t, v, n, buf);
    ww(pa, rw(pa) + v);
    return 0;
}

                                                
int MidiEngine::f_b017c(uint32_t buf, uint32_t t) {
    uint32_t ts, rem; udiv(5000, t, ts, rem);
    uint32_t n = rb(buf);
    QueueEntry e; e.ts = ts;
    for (uint32_t k = 0; k < n; k++) e.words.push_back(rh(buf + 2 + 2 * k));
    queue_.push_back(std::move(e));
    wh(QC + 116, rh(QC + 116) + 1);
    return 0;
}
int MidiEngine::f_b02b4(uint32_t buf) {
    uint32_t nxt = rw(S + 0x14C), now = rw(S + 0x14);
    if (now >= nxt && rb(CFG + 3) == 0) return 0;
    uint32_t step = rw(S + 0x1C);
    uint32_t nw = now + step;
    ww(S + 0x14, nw);
    uint32_t a = buf + 2 + 2 * rb(CFG);
    wh(a, rh(a) | 0x8000);
    if (rb(buf) != 0) {
        if (f_b017c(buf, nw) == 3) return 3;
    } else if (nw < nxt) {
        uint32_t q, r; udiv(step, nxt - nw, q, r);
        q &= 0xFFFF;
        if (r) q = (q + 1) & 0xFFFF;
        ww(S + 0x14, step * q + nw);
    }
    wb(buf, 0); wb(CFG, 0); wb(CFG + 3, 0);
    return 0;
}
int MidiEngine::f_b0368(int t) {
    uint32_t buf = BUF;
    if (rb(CFG + 2) != 0) {
        wb(CFG + 2, 0);
        if (f_b017c(buf, rw(S + 0x14)) == 3) return 3;
        wb(buf, 0); wb(CFG, 0); wb(CFG + 3, 0);
    }
    if (rh(S + 14) == rb(CFG + 1)) {
        if (rb(buf) != 0) {
            uint32_t nw = rw(S + 0x14) + rw(S + 0x1C); ww(S + 0x14, nw);
            uint32_t a = buf + 2 + 2 * rb(CFG);
            wh(a, rh(a) | 0x8000);
            if (f_b017c(buf, nw) == 3) return 3;
        }
        uint32_t nw = rw(S + 0x14) + rw(S + 0x1C); ww(S + 0x14, nw);
        wb(buf, 0);
        f_b017c(buf, nw);
        return 1;
    }
    if (rb(CFG + 3) == 0) {
        for (int c = 0; c < 16; c++) {
            uint32_t m = (rb(MODC + c) + 1) & 255; wb(MODC + c, m);
            if (rb(ch(c, 0x264)) == 2) {
                if (m != 20) continue;
                for (;;) {
                    int note = 0; int idx = f_ae7fc(c, rb(CFG + 8), note);
                    wb(CFG + 8, (uint32_t)idx);
                    if (idx == 255) break;
                    int r = f_af3a8(c, idx, note, rb(ch(c, 0x265)), buf);
                    if (r == 2) {
                        wb(MODC + c, rb(MODC + c) - 1);
                        wb(CFG + 3, 1);
                        r = f_b02b4(buf);
                        return r == 3 ? 3 : 0;
                    }
                    if (r != 0) return r;
                    wb(CFG + 8, rb(CFG + 8) + 1);
                }
                wb(CFG + 8, 0);
                wb(MODC + c, 0); wb(ch(c, 0x264), 0);
            } else if (m == 20) {
                wb(MODC + c, 0); wb(ch(c, 0x264), 0);
            }
        }
    }
    int r = f_afef8(t); if (r != 0) return r;
    r = f_b02b4(buf); if (r == 3) return 3;
    uint32_t pa = pos_a(t);
    if (rw(pa) >= rw(S + 8)) return 0;
    if (rw(S + 0x14) < rw(S + 0x14C)) return 0;
    uint32_t p = rw(pa); ww(pa, p + 1);
    int b = rb(DATA + p);
    if (p + 1 > rw(end_a(t))) return -2;
    uint32_t rs_a = S + 0x2C + t;
    if (b & 0x80) {
        if (b == 0xFF) {
            r = f_affc0(t);
            if (r != 0) return 0;
        } else if (b >= 0xF0) {
            if (b == 0xF0) r = f_b09f8(t, buf);
            else if (b & 8) r = 0;
            else r = f_b0870(b, t);
            if (r == 2) { wb(CFG + 3, 1); return 0; }
            if (!(b & 8)) wb(rs_a, 0);
            if (r != 0) return r;
        } else {
            r = ((b & 0xF0) == 0xB0) ? f_af5fc(b, t, buf) : f_aef30(b, t, buf);
            if (r == 2) { ww(pa, rw(pa) - 1); wb(CFG + 3, 1); return 0; }
            wb(rs_a, (uint32_t)b);
            if (r != 0) return r;
        }
    } else {
        ww(pa, rw(pa) - 1);
        int rs = rb(rs_a);
        if (rs == 0 || rs >= 0xF0) return -4;
        r = ((rs & 0xF0) == 0xB0) ? f_af5fc(rs, t, buf) : f_aef30(rs, t, buf);
        if (r == 2) { wb(CFG + 3, 1); return 0; }
        if (r != 0) return r;
    }
    r = f_b0740(t); if (r != 0) return r;
    return 0;
}
int MidiEngine::f_b06e0() {
    for (;;) {
        int r4 = 0; uint32_t best = 0xFFFFFFFFu;
        int n = rh(S + 14);
        for (int t = 0; t < n; t++)
            if (rw(S + 0x1D0 + 4 * t) == 0 && rw(S + 0x150 + 4 * t) < best) { best = rw(S + 0x150 + 4 * t); r4 = t; }
        int r = f_b0368(r4);
        if (r != 0) return r;
    }
}

                                              
int MidiEngine::start() {
    queue_.clear();
    int r = f_ae29c(BANK, (uint32_t)data_.size(), threshold_);
    if (r != 0) return r;
    end_ = false;
    r = f_b06e0();
    if (r != 1) return r < 0 ? r : -100 - r;
    end_ = true; first_ = true; cur_ = 0;
    return 0;
}
int MidiEngine::driver_block(uint16_t window[256], bool written[256]) {
    for (int s = 0; s < 4; s++) {
        if (queue_.empty()) {
            for (int k = s; k < 4; k++) { window[k * 64] = C4CC; written[k * 64] = true; }
            return end_ ? 1 : 0;
        }
        const QueueEntry& e = queue_.front();
        if (first_) { first_ = false; cur_ = e.ts; }
        uint32_t c = cur_; cur_ = cur_ + 1;
        if (c < e.ts) { window[s * 64] = C4CC; written[s * 64] = true; continue; }
        size_t n = e.words.size();
        if (n > 64) { window[s * 64] = C4CC; written[s * 64] = true; }
        else for (size_t k = 0; k < n; k++) { window[s * 64 + k] = e.words[k]; written[s * 64 + k] = true; }
        queue_.pop_front();
    }
    return 0;
}

}                 
