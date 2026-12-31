                                                                           
                                                                           
                                                                  
#pragma once
#include <cstdint>
#include <cstddef>
#include <vector>
#include <deque>

namespace m65 {

struct QueueEntry { uint32_t ts; std::vector<uint16_t> words; };

class MidiEngine {
public:
                                                                       
    MidiEngine(const uint8_t* flash, size_t flash_len, const uint8_t* midi, size_t midi_len, unsigned threshold = 33);
    int start();                                                                                      
                                                                                                       
                                                                                                   
    int driver_block(uint16_t window[256], bool written[256]);
    struct DriverState { std::deque<QueueEntry> queue; bool end, first; uint32_t cur; };
    DriverState save_driver() const { return {queue_,end_,first_,cur_}; }
    void restore_driver(DriverState& s) noexcept { queue_.swap(s.queue); end_=s.end; first_=s.first; cur_=s.cur; }
    bool finished() const { return queue_.empty() && end_; }
    const std::deque<QueueEntry>& queue() const { return queue_; }
    void test_ae4a0(int c, int note, uint32_t rng, int lsb, int msb, uint32_t& mant, uint32_t& oct) {
        ww(ch(c, 0x258), rng); wb(ch(c, 0x25C), lsb); wb(ch(c, 0x25D), msb); f_ae4a0(c, note, mant, oct); }
private:
    const uint8_t* fl_; size_t fl_len_;
    std::vector<uint8_t> data_;
    std::vector<uint8_t> ram_;
    unsigned threshold_;
    std::deque<QueueEntry> queue_;
    bool end_ = false, first_ = true;
    uint32_t cur_ = 0;

             
    uint8_t rb(uint32_t a) const;
    uint16_t rh(uint32_t a) const { return (uint16_t)(rb(a) | (rb(a + 1) << 8)); }
    uint32_t rw(uint32_t a) const { return (uint32_t)rh(a) | ((uint32_t)rh(a + 2) << 16); }
    void wb(uint32_t a, uint32_t v);
    void wh(uint32_t a, uint32_t v) { wb(a, v); wb(a + 1, v >> 8); }
    void ww(uint32_t a, uint32_t v) { wh(a, v); wh(a + 2, v >> 16); }
    static void udiv(uint32_t divisor, uint32_t dividend, uint32_t& q, uint32_t& r);
    static uint32_t ch(int c, uint32_t off);
    static uint32_t vo(int i, uint32_t off);
    bool is_drum(int c) const;
    bool muted(int c) const;
    uint32_t bank() const { return rw(CFG + 0x14); }
    static uint32_t pos_a(int t) { return S + 0xCC + 4 * t; }
    static uint32_t end_a(int t) { return S + 0x3D4 + 4 * t; }

                         
    uint32_t f_adf24(int t, uint32_t& n);
    int f_b0740(int t);
    uint8_t rd_hdr();
    int f_ae180();
    int f_adfd4();
    void f_b0778();
    void chan_defaults(int c);
    int f_ae29c(uint32_t bank, uint32_t length, unsigned thr);
    int f_aea98(int i, int c, int note);
    void f_b07c4(int i);
    int f_aeedc(int c, int note);
    int f_ae7fc(int c, int start, int& note);
    int f_aeae4(int c, int note);
    int steal_mip(int c, int n, uint32_t now);
    uint32_t f_ae604(int note, int c);
    unsigned vol(unsigned chv, unsigned vel);
    int f_ae854(int c, int v, int note, int vel, uint32_t buf);
    int f_aee58(int c, int v, uint32_t buf);
    int f_b07ec(int c, int v, uint32_t buf);
    void f_ae448(int c, uint32_t rec, uint32_t out);
    void f_ae4a0(int c, int note, uint32_t& mant, uint32_t& oct);
    uint16_t w2(uint32_t rec);
    int f_ae6a0(int c, int v, int note, int msb, int lsb, uint32_t buf);
    int f_af3a8(int c, int v, int note, int val, uint32_t buf);
    int f_af51c(int c, int v, int note, uint32_t buf);
    int f_aef30(int status, int t, uint32_t buf);
    int f_af2d8(int c, int t, uint32_t buf);
    unsigned chv(int c);
    int f_af5fc(int status, int t, uint32_t buf);
    int f_afef8(int t);
    int f_affc0(int t);
    int f_b0870(int status, int t);
    int f_b0924();
    int f_afb64(int t, uint32_t ln, uint32_t nb, uint32_t buf);
    int f_afce0(int t, uint32_t ln, uint32_t nb, uint32_t buf);
    int f_b09f8(int t, uint32_t buf);
    int f_b017c(uint32_t buf, uint32_t t);
    int f_b02b4(uint32_t buf);
    int f_b0368(int t);
    int f_b06e0();

public:
                                       
    static constexpr uint32_t CFG = 0xA8760E14, S = 0xA8760E2C, V = 0xA8761280, BUF = 0xA87615A4;
    static constexpr uint32_t PRIO = 0xA8761626, MIP = 0xA8761646, CHEN = 0xA8761666, MODC = 0xA8761676;
    static constexpr uint32_t Q = 0xA873F5D0, QC = Q + 0x1700, QF = Q + 0x1000;
    static constexpr uint32_t DATA = 0xA9000000;
    static constexpr uint32_t RAM_BASE = 0xA873F000, RAM_SIZE = 0x30000;
    static constexpr uint32_t PITCHTAB = 0xA12121DC, OCTTAB = 0xA1212210, VOLTAB = 0xA12129E2, BANK = 0xA120C3F4;
    static constexpr uint32_t MTHD = 0xA12121D4;
    static constexpr uint16_t C4CC = 0xC4CC;
};

}                 
