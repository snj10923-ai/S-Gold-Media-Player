#include "player.h"
#include "templates.h"
#include <algorithm>
#include <cstring>

namespace m65 {

struct Player::Identity { std::vector<uint8_t> prog,data,flash,file; };
static const int64_t T_HEADSET = 1000000000LL;                                                    
static const int64_t T_SESSION = T_HEADSET + TPL_HEADSET_SPAN + 500000000LL;                            
static const int64_t WRITE_DELAY = 30000;                                                    
static const int64_t WRITE_STEP = 300;                                      
static const int64_t TAIL_MAX = 5000000000LL;                                           

static void cb_pcm(void* u, int64_t t, int16_t l, int16_t r) { ((Player*)u)->on_pcm(t, l, r); }
static void cb_irq(void* u, int64_t t, uint16_t irqs, uint16_t, uint16_t) { ((Player*)u)->on_irq(t, irqs); }

bool Player::init(const uint8_t* prog, size_t plen, const uint8_t* data, size_t dlen, const std::vector<FlashPiece>& pieces) {
    dsp_select_session_midi(false,execution_mode_);
    identity_.reset();
    prog_.assign(prog, prog + plen);
    data_.assign(data, data + dlen);
    size_t need = 0;
    for (auto& p : pieces) need = std::max(need, (size_t)p.off + p.bytes.size());
    flash_.assign(need, 0);
    for (auto& p : pieces) memcpy(flash_.data() + p.off, p.bytes.data(), p.bytes.size());
    return plen > 0 && dlen > 0 && need > 0;
}

void Player::set_execution_mode(DspExecutionMode mode) {
    if(execution_mode_==mode)return;
    execution_mode_=mode;
    if(identity_&&dsp_owned_by(this))dsp_select_session_midi(!wav_&&!amr_,mode);
}

void Player::push(int64_t t, int type, uint32_t idx, uint32_t val, uint32_t freq, unsigned size) {
    Ev e; e.e.t = t; e.e.type = type; e.e.idx = idx; e.e.val = val; e.e.freq = freq; e.e.size = size; e.seq = seq_++;
    evq_.push(e);
}

static uint16_t fl16(const std::vector<uint8_t>& f, uint32_t off) {
    return off + 1 < f.size() ? (uint16_t)(f[off] | (f[off + 1] << 8)) : 0;
}

                                                                            
void Player::start_session(const TplEvent* tpl, size_t n, int64_t first) {
    position_samples_=0;
    identity_=std::make_shared<Identity>(Identity{prog_,data_,flash_,file_});
    evq_ = decltype(evq_)(); seq_ = 0; pcm_.clear();
    blocks_on_ = song_done_ = finished_ = false; zero_run_ = 0; mute_left_ = 5; chunk_idx_ = 0; last_pcm_t_ = 0;
    dsp_select_session_midi(!wav_ && !amr_,execution_mode_);
    dsp_init(prog_.data(), prog_.size(), data_.data(), data_.size());
    dsp_set_callbacks(cb_pcm, cb_irq, this);
    for (const TplEvent& e : TPL_BOOT) {
        uint32_t v = (e.type & 0x100) ? fl16(flash_, e.val) : e.val;
        push(e.t, e.type & 0xFF, e.idx, v, e.freq, e.size);
    }
    for (const TplEvent& e : TPL_HEADSET) {
        uint32_t v = (e.type & 0x100) ? fl16(flash_, e.val) : e.val;
        push(T_HEADSET + e.t, e.type & 0xFF, e.idx, v, e.freq, e.size);
    }
    for (size_t i = 0; i < n; i++) {
        const TplEvent& e = tpl[i];
        uint32_t v = (e.type & 0x100) ? fl16(flash_, e.val) : e.val;
        push(T_SESSION + e.t, e.type & 0xFF, e.idx, v, e.freq, e.size);
    }
    t_first_block_ = T_SESSION + first;
    t_out_ = t_first_block_;
}

                                                                                                
                                                                                                
static const int AMR_FRAME_BYTES[16] = {13, 14, 16, 18, 20, 21, 27, 32, 6, -1, -1, -1, -1, -1, -1, 1};

static bool split_amr(const uint8_t* p, size_t n, std::vector<std::vector<uint8_t>>& out) {
    out.clear();
    if (n < 6 || memcmp(p, "#!AMR\n", 6) != 0) return false;
    size_t i = 6;
    while (i < n) {
        int len = AMR_FRAME_BYTES[(p[i] >> 3) & 15];
        if (len < 0) return false;
        if (i + len > n) break;                                 
        out.emplace_back(p + i, p + i + len);
        i += len;
    }
    return !out.empty();
}

int Player::load(const uint8_t* file, size_t len) {
    dsp_select_session_midi(false,execution_mode_);
    identity_.reset();
    last_error_ = 0;
    file_.assign(file, file + len);
    amr_ = false;
    if (len >= 6 && !memcmp(file, "#!AMR", 5)) {
                                                                                                            
                                                                                                   
        if (!split_amr(file, len, amr_frames_)) return last_error_ = -12;
        amr_ = true; wav_ = false; amr_end_sent_ = false;
        eng_.reset(); chunks_.clear();
        rate_ = 8000;                                                    
        duration_ms_ = (int)(amr_frames_.size() * 20);
        chunk_idx_ = 0;
        start_session(TPL_AMR, sizeof(TPL_AMR) / sizeof(TPL_AMR[0]), TPL_AMR_FIRST);
        send_amr_frame(t_first_block_);
        return 0;
    }
    if (len >= 4 && !memcmp(file, "RIFF", 4)) {
        WavInfo w;
        if (!parse_wav(file, len, w)) return last_error_ = -10;
                                                                                         
        if (w.format != 0x11 || w.channels != 1 || w.block_align != 256) return last_error_ = -11;
        const TplEvent* tpl; size_t n; int64_t first;
        if (w.rate == 16000) { tpl = TPL_WAV16; n = sizeof(TPL_WAV16) / sizeof(TPL_WAV16[0]); first = TPL_WAV16_FIRST; }
        else if (w.rate == 8000) { tpl = TPL_WAV8; n = sizeof(TPL_WAV8) / sizeof(TPL_WAV8[0]); first = TPL_WAV8_FIRST; }
        else return last_error_ = -11;
        wav_ = true;
        eng_.reset();
        chunks_ = make_wav_chunks(w.data, w.rate);
        rate_ = 16000;                                                                         
        duration_ms_ = (int)(chunks_.size() * 20);
        start_session(tpl, n, first);
        send_chunk(t_first_block_);
        return 0;
    }
    wav_ = false;
    chunks_.clear();
    eng_.reset(new MidiEngine(flash_.data(), flash_.size(), file_.data(), file_.size(), 33));
    try { int r = eng_->start(); if (r != 0) return last_error_ = r; } catch (...) { return last_error_ = -1000; }
    {
        const auto& q = eng_->queue();
        duration_ms_ = q.empty() ? 0 : (int)((q.back().ts - q.front().ts) * 5);
    }
    rate_ = 32000;
    start_session(TPL_MIDI, sizeof(TPL_MIDI) / sizeof(TPL_MIDI[0]), TPL_MIDI_FIRST_BLOCK);
    send_block(t_first_block_);                                                                         
    return 0;
}

                                                                                                      
void Player::send_block(int64_t t_com) {
    uint16_t w[256]; bool wr[256];
    memset(wr, 0, sizeof wr);
    int r = eng_->driver_block(w, wr);
    int n = 0; for (int i = 0; i < 256; i++) n += wr[i];
    int64_t t = t_com - n * WRITE_STEP - 500;
    for (int i = 255; i >= 0; i--) if (wr[i]) { push(t, 10, MIDI_WINDOW + 2 * i, w[i], 0, 2); t += WRITE_STEP; }
    push(t_com, 3, 0, 0x400, 0, 0);
    blocks_on_ = true;
    if (r == 1) { song_done_ = true; t_song_done_ = t_com; }
}

                                                                                                   
                                                                                                                 
void Player::send_mute_block(int64_t t_com) {
    int64_t t = t_com - 82 * WRITE_STEP - 500;
    int k = 0;
    for (int v = 0; v < 39; v++) {
        push(t, 10, MIDI_WINDOW + 2 * k++, 0x2000 | (v << 2), 0, 2); t += WRITE_STEP;
        push(t, 10, MIDI_WINDOW + 2 * k++, 0, 0, 2); t += WRITE_STEP;
    }
    push(t, 10, MIDI_WINDOW + 2 * k++, 0xA0A0, 0, 2); t += WRITE_STEP;
    push(t, 10, MIDI_WINDOW + 2 * k++, 0, 0, 2); t += WRITE_STEP;
    push(t, 10, MIDI_WINDOW + 2 * 128, 0xC4CC, 0, 2); t += WRITE_STEP;
    push(t, 10, MIDI_WINDOW + 2 * 192, 0xC4CC, 0, 2);
    push(t_com, 3, 0, 0x400, 0, 0);
}

                                                                                       
void Player::send_chunk(int64_t t_com) {
    const auto& c = chunks_[chunk_idx_++];
    int64_t t = t_com - 96 * WRITE_STEP - 500;
    for (int i = 95; i >= 0; i--) { push(t, 10, WAV_WINDOW + 2 * i, c[i], 0, 2); t += WRITE_STEP; }
    push(t_com, 3, 0, 0x200, 0, 0);
    blocks_on_ = true;
    if (chunk_idx_ >= chunks_.size()) { song_done_ = true; t_song_done_ = t_com; mute_left_ = 0; }
}

                                                                                                       
                       
void Player::send_amr_frame(int64_t t_com) {
    const auto& f = amr_frames_[chunk_idx_++];
    size_t n = f.size(), words = n / 4;
    int64_t t = t_com - (int64_t)(words + n % 4) * WRITE_STEP - 500;
    size_t i = 0;
    for (; i + 4 <= n; i += 4) {
        uint32_t v = f[i] | (f[i + 1] << 8) | (f[i + 2] << 16) | ((uint32_t)f[i + 3] << 24);
        push(t, 10, AMR_WINDOW + i, v, 0, 4); t += WRITE_STEP;
    }
    for (; i < n; i++) { push(t, 10, AMR_WINDOW + i, f[i], 0, 1); t += WRITE_STEP; }
    push(t_com, 3, 0, 0x2000, 0, 0);
    blocks_on_ = true;
    if (chunk_idx_ >= amr_frames_.size()) { song_done_ = true; t_song_done_ = t_com; mute_left_ = 0; }
}

void Player::on_irq(int64_t t, uint16_t irqs) {
    if (!(irqs & 2) || !blocks_on_ || t <= t_first_block_) return;
                                                                                            
    int64_t t_com = t + WRITE_DELAY + 256 * WRITE_STEP + 500;
    if (amr_) {
        if (!song_done_) send_amr_frame(t_com);
        else if (!amr_end_sent_) {                                                                         
            amr_end_sent_ = true;
            for (const TplEvent& e : TPL_AMR_END) push(t + e.t, e.type & 0xFF, e.idx, e.val, e.freq, e.size);
        }
        return;
    }
    if (wav_) { if (!song_done_) send_chunk(t_com); return; }
    if (song_done_) {
        if (mute_left_ > 0) { mute_left_--; send_mute_block(t_com); }
        return;
    }
    send_block(t_com);
}

void Player::on_pcm(int64_t t, int16_t l, int16_t r) {
    if (t < t_out_) return;
    last_pcm_t_ = t;
    pcm_.push_back(l);
    zero_run_ = (l == 0 && r == 0) ? zero_run_ + 1 : 0;
}

size_t Player::render(int16_t* out, size_t n) {
    const size_t zero_end = (size_t)rate_ / 4;                                                                   
    while (pcm_.size() < n && !finished_) {
        int64_t now = dsp_now();
        if (!evq_.empty() && evq_.top().e.t <= now) { DspEvent e = evq_.top().e; evq_.pop(); dsp_apply(e); continue; }
        int64_t target = now + 200000;
        if (!evq_.empty()) target = std::min(target, evq_.top().e.t);
        dsp_run_until(target);
        if (dsp_now() > t_first_block_ + 10000000000LL && last_pcm_t_ < t_first_block_) {
            finished_ = true; last_error_ = -20;                                                               
        }
                                                                                                        
        if (amr_end_sent_ && evq_.empty() && dsp_now() > last_pcm_t_ + 300000000LL) finished_ = true;
        if (song_done_ && evq_.empty()) {
            if (dsp_now() > t_song_done_ + TAIL_MAX) finished_ = true;
            if (mute_left_ == 0 && zero_run_ >= zero_end) finished_ = true;
        }
    }
    size_t k = std::min(n, pcm_.size());
    for (size_t i = 0; i < k; i++) { out[i] = pcm_.front(); pcm_.pop_front(); }
    position_samples_ += k;
    return k;
}


struct Player::Snapshot {
    std::shared_ptr<const Identity> identity;
    std::shared_ptr<const DspSnapshot> dsp;
    decltype(evq_) evq; decltype(pcm_) pcm;
    std::unique_ptr<MidiEngine::DriverState> midi;
    decltype(Player::seq_) seq_;
    decltype(Player::wav_) wav_;
    decltype(Player::amr_) amr_;
    decltype(Player::amr_end_sent_) amr_end_sent_;
    decltype(Player::mute_left_) mute_left_;
    decltype(Player::chunk_idx_) chunk_idx_;
    decltype(Player::t_first_block_) t_first_block_;
    decltype(Player::t_out_) t_out_;
    decltype(Player::blocks_on_) blocks_on_;
    decltype(Player::song_done_) song_done_;
    decltype(Player::finished_) finished_;
    decltype(Player::t_song_done_) t_song_done_;
    decltype(Player::last_pcm_t_) last_pcm_t_;
    decltype(Player::zero_run_) zero_run_;
    decltype(Player::last_error_) last_error_;
    decltype(Player::duration_ms_) duration_ms_;
    decltype(Player::rate_) rate_;
    decltype(Player::position_samples_) position_samples_;
};
std::shared_ptr<const Player::Snapshot> Player::save_state() const {
    if (!identity_ || !dsp_owned_by(this)) return {};
    auto s=std::make_shared<Snapshot>(); s->identity=identity_; s->dsp=dsp_save_snapshot();
    s->evq=evq_; s->pcm=pcm_; if (eng_) s->midi=std::make_unique<MidiEngine::DriverState>(eng_->save_driver());
    s->seq_=seq_;
    s->wav_=wav_;
    s->amr_=amr_;
    s->amr_end_sent_=amr_end_sent_;
    s->mute_left_=mute_left_;
    s->chunk_idx_=chunk_idx_;
    s->t_first_block_=t_first_block_;
    s->t_out_=t_out_;
    s->blocks_on_=blocks_on_;
    s->song_done_=song_done_;
    s->finished_=finished_;
    s->t_song_done_=t_song_done_;
    s->last_pcm_t_=last_pcm_t_;
    s->zero_run_=zero_run_;
    s->last_error_=last_error_;
    s->duration_ms_=duration_ms_;
    s->rate_=rate_;
    s->position_samples_=position_samples_;
    return s;
}
bool Player::restore_state(const Snapshot& s) {
    if (!identity_ || !s.identity || !s.dsp || !dsp_owned_by(this) || bool(eng_)!=bool(s.midi)) return false;
    if (identity_!=s.identity && (prog_!=s.identity->prog || data_!=s.identity->data || flash_!=s.identity->flash || file_!=s.identity->file)) return false;
    auto evq=s.evq; auto pcm=s.pcm; std::unique_ptr<MidiEngine::DriverState> midi;
    if (s.midi) midi=std::make_unique<MidiEngine::DriverState>(*s.midi);
    if (!dsp_restore_snapshot(*s.dsp)) return false;
    evq_.swap(evq); pcm_.swap(pcm); if (midi) eng_->restore_driver(*midi);
    seq_=s.seq_;
    wav_=s.wav_;
    amr_=s.amr_;
    amr_end_sent_=s.amr_end_sent_;
    mute_left_=s.mute_left_;
    chunk_idx_=s.chunk_idx_;
    t_first_block_=s.t_first_block_;
    t_out_=s.t_out_;
    blocks_on_=s.blocks_on_;
    song_done_=s.song_done_;
    finished_=s.finished_;
    t_song_done_=s.t_song_done_;
    last_pcm_t_=s.last_pcm_t_;
    zero_run_=s.zero_run_;
    last_error_=s.last_error_;
    duration_ms_=s.duration_ms_;
    rate_=s.rate_;
    position_samples_=s.position_samples_;
    return true;
}
size_t Player::snapshot_bytes(const Snapshot& s) {
    size_t n=sizeof(s)+dsp_snapshot_bytes(*s.dsp)+s.evq.size()*sizeof(Ev)+s.pcm.size()*sizeof(int16_t);
    if (s.midi) { n+=sizeof(*s.midi); for (auto& e:s.midi->queue) n+=sizeof(e)+e.words.capacity()*sizeof(uint16_t); }
    return n;
}
}                 
