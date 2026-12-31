                                                                                                           
                                                                                                               
#pragma once
#include <cstdint>
#include <cstddef>
#include <vector>
#include <array>

namespace m65 {

struct WavInfo { unsigned format = 0, channels = 0, rate = 0, block_align = 0, bits = 0; std::vector<uint8_t> data; };

                                                                       
bool parse_wav(const uint8_t* p, size_t n, WavInfo& out);

                                                              
std::vector<std::array<uint16_t, 96>> make_wav_chunks(const std::vector<uint8_t>& data, unsigned rate, unsigned ima_block = 256);

}                 
