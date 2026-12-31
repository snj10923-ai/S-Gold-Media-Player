                                                                                                 
#pragma once
#include <cstdint>
#include <cstddef>
#include <memory>

namespace m65 {

struct DspEvent {
    int64_t t;               
    int type;                                                                                                                        
    uint32_t idx, val, freq;
    unsigned size;
};

typedef void (*DspPcmCallback)(void* user, int64_t t, int16_t left, int16_t right);
typedef void (*DspIrqCallback)(void* user, int64_t t, uint16_t mcu_irqs, uint16_t out_events, uint16_t outputs);

                                                                      
bool dsp_init(const uint8_t* prog_rom, size_t prog_len, const uint8_t* data_rom, size_t data_len);
                                                                              
                                                                                  
enum class DspExecutionMode { Environment, Interpreter, Hybrid };
void dsp_select_session_midi(bool midi, DspExecutionMode mode=DspExecutionMode::Environment);
#ifdef PMB887X_DSP_TESTS
struct DspSnapshot;
bool dsp_test_equal_snapshot(const DspSnapshot&,const DspSnapshot&);
#endif
bool dsp_hot_enabled();
uint64_t dsp_dynamic_hits();
void dsp_set_callbacks(DspPcmCallback pcm, DspIrqCallback irq, void* user);
void dsp_apply(const DspEvent& e);                                                      
void dsp_run_until(int64_t t_ns);                                              
int64_t dsp_now();
uint64_t dsp_icount();
struct DspSnapshot;
std::shared_ptr<const DspSnapshot> dsp_save_snapshot();
bool dsp_restore_snapshot(const DspSnapshot&);
bool dsp_owned_by(const void*);
size_t dsp_snapshot_bytes(const DspSnapshot&);

}                 
