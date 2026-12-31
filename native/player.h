                                                                                
                                                                        
#pragma once
#include <cstdint>
#include <cstddef>
#include <vector>
#include <deque>
#include <queue>
#include <array>
#include <memory>
#include "dsp_core.h"
#include "midi_engine.h"
#include "wav_feed.h"

namespace m65 {

                                                                                                 
struct FlashPiece { uint32_t off; std::vector<uint8_t> bytes; };
struct TplEvent;

class Player {
public:
                                                                                      
    bool init(const uint8_t* prog, size_t plen, const uint8_t* data, size_t dlen, const std::vector<FlashPiece>& pieces);
                                                                                           
                                                                                     
                                         
    int load(const uint8_t* file, size_t len);
                                                                               
    void set_execution_mode(DspExecutionMode mode);
    DspExecutionMode execution_mode() const { return execution_mode_; }
    bool load_midi(const uint8_t* midi, size_t len) { return load(midi, len) == 0; }
                                                                                                  
    size_t render(int16_t* out, size_t n);
    bool finished() const { return finished_; }
    int last_error() const { return last_error_; }
    int rate() const { return rate_; }                                                       
    int duration_ms() const { return duration_ms_; }                   

    struct Snapshot;
    std::shared_ptr<const Snapshot> save_state() const;
    bool restore_state(const Snapshot&);
    static size_t snapshot_bytes(const Snapshot&);
    uint64_t position_samples() const { return position_samples_; }
                                          
    void on_pcm(int64_t t, int16_t l, int16_t r);
    void on_irq(int64_t t, uint16_t irqs);
private:
    DspExecutionMode execution_mode_=DspExecutionMode::Environment;
    struct Identity;
    std::shared_ptr<const Identity> identity_;
    uint64_t position_samples_ = 0;
    struct Ev { DspEvent e; uint64_t seq; };
    struct Cmp { bool operator()(const Ev& a, const Ev& b) const { return a.e.t != b.e.t ? a.e.t > b.e.t : a.seq > b.seq; } };
    std::priority_queue<Ev, std::vector<Ev>, Cmp> evq_;
    uint64_t seq_ = 0;
    void push(int64_t t, int type, uint32_t idx, uint32_t val, uint32_t freq, unsigned size);
    void start_session(const TplEvent* tpl, size_t n, int64_t first);
    void send_block(int64_t t_com);
    void send_mute_block(int64_t t_com);
    void send_chunk(int64_t t_com);
    void send_amr_frame(int64_t t_com);
    bool wav_ = false, amr_ = false, amr_end_sent_ = false;
    std::vector<std::vector<uint8_t>> amr_frames_;
    int mute_left_ = 0;
    std::vector<uint8_t> prog_, data_, flash_;
    std::unique_ptr<MidiEngine> eng_;
    std::vector<std::array<uint16_t, 96>> chunks_;
    size_t chunk_idx_ = 0;
    std::deque<int16_t> pcm_;
    int64_t t_first_block_ = 0, t_out_ = 0;
    bool blocks_on_ = false, song_done_ = false, finished_ = false;
    int64_t t_song_done_ = 0;
    int64_t last_pcm_t_ = 0;
    size_t zero_run_ = 0;
    std::vector<uint8_t> file_;
    int last_error_ = 0;
    int duration_ms_ = 0;
    int rate_ = 32000;
};

}                 
