                                                                              
                                                                                     
#pragma once
#include <cstdint>
#include <cmath>
#include <algorithm>
namespace m65 {
class HeadsetVolume {
    uint8_t reg50_ = 0xb9;                                                               
    uint8_t reg53_ = 0x96;
    uint32_t q16_ = 65536;
    static uint32_t path(uint8_t reg, int threshold) {
        const int code = reg & 0x7f;
        if (code > 56) return 0;
        if (code <= threshold) return 65536;
        return static_cast<uint32_t>(65536.0 * std::pow(10.0, (threshold-code)/20.0));
    }
    void update() { q16_ = std::max(path(reg50_,3),path(reg53_,22)); }
public:
    void write(uint8_t reg, uint8_t value) {
        if (reg==0x50) reg50_=value;
        else if (reg==0x53) reg53_=value;
        else return;
        update();
    }
    void set_level(int n) {
        n=std::max(1,std::min(4,n));
        write(0x53,static_cast<uint8_t>(0x96+4*(4-n)));
    }
    uint8_t reg53() const { return reg53_; }
    uint32_t gain() const { return q16_; }
    int16_t output(int16_t sample) const {
                                                                                        
        return static_cast<int16_t>((static_cast<int64_t>(sample)*q16_)/65536);
    }
};
}
