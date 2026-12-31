#include "wav_feed.h"
#include <cstring>

namespace m65 {

static uint32_t le32(const uint8_t* p) { return p[0] | p[1] << 8 | p[2] << 16 | (uint32_t)p[3] << 24; }
static uint16_t le16(const uint8_t* p) { return (uint16_t)(p[0] | p[1] << 8); }

bool parse_wav(const uint8_t* p, size_t n, WavInfo& out) {
    if (n < 12 || memcmp(p, "RIFF", 4) || memcmp(p + 8, "WAVE", 4)) return false;
    size_t o = 12; bool fmt = false, data = false;
    while (o + 8 <= n) {
        uint32_t sz = le32(p + o + 4);
        const uint8_t* c = p + o + 8;
        size_t avail = n - (o + 8);
        if (!memcmp(p + o, "fmt ", 4) && sz >= 16 && avail >= 16) {
            out.format = le16(c); out.channels = le16(c + 2); out.rate = le32(c + 4);
            out.block_align = le16(c + 12); out.bits = le16(c + 14); fmt = true;
        } else if (!memcmp(p + o, "data", 4)) {
            size_t len = sz < avail ? sz : avail;
            out.data.assign(c, c + len); data = true;
        }
        o += 8 + (size_t)sz + (sz & 1);
    }
    return fmt && data;
}

                                 
std::vector<std::array<uint16_t, 96>> make_wav_chunks(const std::vector<uint8_t>& d, unsigned rate, unsigned blk) {
                                                                                                     
    const int nwn = (int)(rate / 800);
    struct Frame { uint16_t mark, len; std::vector<uint16_t> w; };
    std::vector<Frame> frames;
    size_t n = d.size(), pos = 0; int D = 0;
    auto w16 = [&](size_t i) -> uint16_t { return i + 1 < n ? (uint16_t)(d[i] | d[i + 1] << 8) : (i < n ? d[i] : 0); };
    while (pos < n) {
        int nw = D >= 4 ? nwn - 1 : nwn;
        Frame f; f.mark = 0xFFFF; bool hdr = false; int got = 0;
        while (got < nw && pos < n) {
            if (pos % blk == 0) {
                f.mark = (uint16_t)got; hdr = true;
                f.w.push_back(w16(pos)); f.w.push_back(w16(pos + 2)); pos += 4;
            }
            f.w.push_back(w16(pos)); pos += 2; got++;
        }
        D = D - (nw == nwn - 1 ? 4 : 0) + (hdr ? 1 : 0);
        f.len = (uint16_t)f.w.size();
        frames.push_back(f);
    }
    size_t nreal = frames.size();
    size_t eof_chunk = nreal ? (nreal - 1) / 4 : 0;
    auto zero = [](uint16_t mark, uint16_t len) { Frame f; f.mark = mark; f.len = len; f.w.assign(len, 0); return f; };
    const uint16_t L = (uint16_t)nwn, LH = (uint16_t)(nwn + 2);
    while (frames.size() % 4) frames.push_back(zero(0xFFFF, L));
    frames.push_back(zero(0, LH)); frames.push_back(zero(0, LH));
    frames.push_back(zero(0xFFFF, L)); frames.push_back(zero(0xFFFF, L));
    for (int i = 0; i < 4; i++) frames.push_back(zero(0xFFFF, L));
    std::vector<std::array<uint16_t, 96>> chunks;
    std::array<uint16_t, 96> buf{};
    for (size_t c = 0; c < frames.size() / 4; c++) {
        if (c >= eof_chunk) buf.fill(0);
        for (int s = 0; s < 4; s++) {
            const Frame& f = frames[c * 4 + s];
            buf[s * 24] = f.mark; buf[s * 24 + 1] = f.len;
            for (size_t i = 0; i < f.w.size() && 2 + i < 24; i++) buf[s * 24 + 2 + i] = f.w[i];
        }
        chunks.push_back(buf);
    }
    return chunks;
}

}                 
