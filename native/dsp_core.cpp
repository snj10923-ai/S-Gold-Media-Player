                                                                                                       
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <cstdint>
#include <vector>
#include <algorithm>
#include <string>
#include "glue.h"
#include "dsp_core.h"
#include "interpreter.h"
#include "register.h"
#include "r22_dynamic.h"
#ifdef M65_R6_BLOCK
#include "r6_block.h"
#ifdef M65_R7_REP
#include "r7_rep.h"
#endif
#endif

#ifdef M65_R9_JIT
#include "r9_jit.h"
#endif

#define NS 1000000000ULL
static glue_cfg_t cfgs; static glue_cfg_t* cfg = &cfgs;
static std::vector<uint8_t> prog_rom, data_rom;
static uint16_t program[65536], dataw[65536];
static size_t active_pbank = SIZE_MAX, active_dbank = SIZE_MAX;
namespace m65mem {
uint16_t* g_prog = program;
uint16_t* g_data = dataw;
uint16_t g_mmio_base = 0, g_mmio_size = 0, g_shared_base = 0xFFFF, g_data_rom_base = 0, g_y_base = 0;
}
static uint8_t irq_lines_v = 0;
static Teakra::RegisterState regs;
static Teakra::MemoryInterface mem;
static Teakra::Interpreter* interp;
static uint64_t cycles = 0, base_cycles = 0, bus_cycles = 0;
static int64_t base_ns = 0;
static uint32_t frequency = 0;
static bool halted = false, core_disabled = false;
static uint32_t cur_pc = 0; static uint64_t icount = 0; static FILE* itf = nullptr; static uint64_t ilimit = 0; static FILE* pcf = nullptr; static uint64_t pclimit = 0; static FILE* chkf = nullptr; static uint64_t chkn = 256; static int64_t tfrom = 0; static uint64_t istart = 0; static uint64_t stopi = 0; static uint64_t tcount = 0;
static uint16_t rom_version = 0x0602;
static bool core_clock_enabled = false;
static uint32_t core_fdsp = 0;
static m65::DspPcmCallback pcm_cb = nullptr; static m65::DspIrqCallback irq_cb = nullptr; static void* cb_user = nullptr;

static int64_t get_time() {
    if (frequency == 0) return base_ns;
    return base_ns + (int64_t)((unsigned __int128)(cycles - base_cycles) * NS / frequency);
}
static void flush_bus() {
    if (cycles != bus_cycles) { size_t d = cycles - bus_cycles; bus_cycles = cycles; glue_advance(d); }
}
static void load_words(uint16_t* dst, const uint8_t* src, size_t words) {
    for (size_t i = 0; i < words; i++) dst[i] = src[2*i] | (src[2*i+1] << 8);
}
static void map_pbank(size_t bank) {
    size_t fixed = cfg->program_bank_base - cfg->program_rom_base;
    size_t bw = 0x10000 - cfg->program_bank_base;
    if (active_pbank == bank) return;
    if (bank >= cfg->program_bank_count) { fprintf(stderr, "bad pbank %zu\n", bank); return; }
    load_words(program + cfg->program_bank_base, prog_rom.data() + (fixed + bank*bw)*2, bw);
    if(r22::enabled())r22::bank_caches.map(bank,cfg->program_bank_count,cfg->program_bank_base,bw);
    active_pbank = bank;
}
static void map_dbank(size_t bank) {
    size_t fixed = cfg->data_bank_base - cfg->data_rom_base;
    size_t bw = cfg->shared_base - cfg->data_bank_base;
    if (active_dbank == bank) return;
    if (bank >= cfg->data_bank_count) { fprintf(stderr, "bad dbank %zu\n", bank); return; }
    load_words(dataw + cfg->data_bank_base, data_rom.data() + (fixed + bank*bw)*2, bw);
    active_dbank = bank;
}
extern "C" {
uint16_t sim_program_read(uint32_t a) { return a < 65536 ? program[a] : 0xFFFF; }
void sim_program_write(uint32_t a, uint16_t v) {
    if (a >= 65536 || a >= cfg->program_rom_base) return;
    if(program[a]!=v && r22::enabled())r22::bank_caches.invalidate(a,1);
    program[a] = v;
}
static inline bool is_mmio(uint16_t a) { return a >= cfg->mmio_base && a - cfg->mmio_base < cfg->mmio_size; }
uint16_t sim_data_read(uint16_t a) {
    if (is_mmio(a)) { flush_bus(); return glue_read(a); }
    return dataw[a];
}
void sim_data_write(uint16_t a, uint16_t v) {
    if (is_mmio(a)) { flush_bus(); glue_write(a, v); return; }
    if (a >= cfg->shared_base) { dataw[a] = v; return; }
    if (a < cfg->data_rom_base) dataw[a] = v;
}
uint16_t sim_data_read_xz(uint16_t a) { if (a >= cfg->y_space_base) return 0; return sim_data_read(a); }
uint16_t sim_data_read_y(uint16_t a) { if (a < cfg->y_space_base) return 0; return sim_data_read(a); }

static void h_set_page(uint16_t page) {
    map_pbank((page >> cfg->program_page_shift) & cfg->page_field_mask);
    map_dbank(page & cfg->page_field_mask);
}
static void h_set_core_disabled(bool d) { core_disabled = d; }
static void h_set_irq(uint8_t lines) { irq_lines_v = lines & 7; }
static uint32_t h_get_pc(void) { return cur_pc; }
static uint16_t h_data_read(uint16_t a) { return dataw[a]; }
static void h_data_write(uint16_t a, uint16_t v) { dataw[a] = v; }
static uint32_t h_ssc(uint32_t v) { (void)v; return 0; }
static int64_t h_time(void) { return get_time(); }
static void h_events_changed(void) {
    uint16_t irqs = glue_take_irqs();
    uint16_t oe = glue_take_out_events();
    uint16_t outs = glue_outputs();
    if (irq_cb) irq_cb(cb_user, get_time(), irqs, oe, outs);
}
                      
void sim_pcm_push(int64_t t, const uint16_t* s) {
    if (pcm_cb) pcm_cb(cb_user, t, (int16_t)s[0], (int16_t)s[1]);
}
void sim_pcm_format(unsigned rate, unsigned ch) { (void)rate; (void)ch; }
}

static void apply_clock() {
    glue_set_clock(core_clock_enabled);
    uint32_t f = core_clock_enabled ? core_fdsp : 0;
    if (f != frequency) {
        base_ns = get_time(); base_cycles = cycles; frequency = f;
        glue_set_frequency(f);
    }
}
static void runtime_reset() {
    load_words(program + cfg->program_rom_base, prog_rom.data(), cfg->program_bank_base - cfg->program_rom_base);
    if(r22::enabled())r22::bank_caches.invalidate(cfg->program_rom_base,cfg->program_bank_base-cfg->program_rom_base);
    load_words(dataw + cfg->data_rom_base, data_rom.data(), cfg->data_bank_base - cfg->data_rom_base);
    glue_reset();
    regs = Teakra::RegisterState();
                                                                             
                                                                          
    interp->idle = false;
    interp->delay_left = 0;
    interp->delay_target = 0;
    interp->delay_int = false;
    interp->delay_hint = 2;
    interp->slot_override = 0;
    interp->delay_ctx = false;
    interp->skip_service = false;
    regs.pc = cfg->program_rom_base + 2;
    dataw[cfg->shared_base] = rom_version;
    core_disabled = false; halted = false;
}
#ifdef R6_COUNT
static uint64_t r6_hits=0;
struct R6Report {~R6Report(){fprintf(stderr,"R6_BLOCK hits=%llu instructions=%llu\n",(unsigned long long)r6_hits,(unsigned long long)(7*r6_hits));}};
static R6Report r6_report;
#endif
#ifdef R7_COUNT
static uint64_t r7_hits=0,r7_steps=0;
struct R7Report {~R7Report(){fprintf(stderr,"R7_REP hits=%llu instructions=%llu\n",(unsigned long long)r7_hits,(unsigned long long)r7_steps);}};
static R7Report r7_report;
#endif
template<bool Hot> static void run_core_impl(size_t budget) {
    size_t i = 0;
#ifdef M65_R6_BLOCK
    const bool r6_on=r6::enabled();
#endif
#ifdef M65_R7_REP
    const bool r7_on=r7::enabled();
#endif
#ifdef M65_R9_JIT
    const bool r9_on=r9::enabled();
    if(r9_on){(void)r9::cache();static bool registered=(std::atexit(r9::report),true);(void)registered;}
#endif
    while (i < budget) {
        if constexpr(Hot){
            auto r=r22::execute(*r22::bank_caches.active,regs,program,dataw,budget-i,core_disabled,irq_lines_v,interp->delay_left,interp->skip_service);
            if(r.n){interp->slot_override=0;cur_pc=regs.pc-1;i+=r.n;cycles+=r.n;continue;}
        }

#ifdef M65_R9_JIT
        if(r9_on && regs.pc<65535 && r5::index(program[regs.pc])>=0){
            unsigned n=r9::execute(r9::cache(),regs,program,budget-i,core_disabled,irq_lines_v,interp->delay_left,interp->skip_service);
            if(n){
                interp->slot_override=0;
                cur_pc=regs.pc+n-1;regs.pc+=n;
                i+=n;cycles+=n;continue;
            }
        }
#endif

#ifdef M65_R7_REP
        if (r7_on && regs.rep) {
            unsigned n=r7::eligible(regs,program,budget-i,core_disabled,irq_lines_v,interp->delay_left,interp->skip_service);
            if(n){
                const auto pc=regs.pc;
                r7::execute(regs,dataw,n);
                interp->slot_override=0;
                cur_pc=pc;
                i+=n;cycles+=n;
#ifdef R7_COUNT
                ++r7_hits;r7_steps+=n;
#endif
                continue;
            }
        }
#endif
#ifdef M65_R6_BLOCK
        if (r6_on && regs.pc < 65536 && program[regs.pc] == r6::ops[0] && r6::eligible(regs,program,budget-i,core_disabled,irq_lines_v,interp->delay_left,interp->skip_service)) {
            auto f=r6::cache().fn[6];
            if(f){
                f(&regs);
                interp->slot_override=0;
                cur_pc=regs.pc+6;regs.pc+=7;
                i+=7;cycles+=7;
#ifdef R6_COUNT
                ++r6_hits;
#endif
                continue;
            }
        }
#endif
        interp->Service();
        cur_pc = regs.pc;
        interp->Step();
        i++;
        cycles++;                                                                      
        if (core_disabled) break;
    }
    icount += i;
    flush_bus();
}
                                                                                  
static bool r49_hot=false;
static bool r49_policy(){static const bool on=[](){const char* p=std::getenv("M65_R49_FORMAT");return p&&!std::strcmp(p,"1");}();return on;}
static void run_core(size_t budget) {
    if(r49_hot)run_core_impl<true>(budget);else run_core_impl<false>(budget);
}
static void run_until(int64_t target) {
    while (get_time() < target) {
        if (frequency == 0) { base_ns = target; base_cycles = cycles; return; }
        uint64_t goal = base_cycles + (uint64_t)(((unsigned __int128)(target - base_ns) * frequency + NS - 1) / NS);
        size_t budget = goal > cycles ? goal - cycles : 1;
        size_t next = glue_next_event(); if (next == 0) next = 1;
        if (core_disabled && glue_irq_lines() != 0) core_disabled = false;
        bool sleeping = halted || core_disabled;
        size_t slice = std::min(std::min(budget, next), (size_t)4096);
        if (sleeping) { cycles += slice; flush_bus(); }
        else run_core(slice);
    }
}
typedef m65::DspEvent Ev;
static void apply_event(const Ev& e) {
    switch (e.type) {
    case 0: glue_take_irqs(); glue_take_out_events(); runtime_reset(); apply_clock();
        if (irq_cb) irq_cb(cb_user, e.t, 0, 0, 0); break;
    case 1: core_clock_enabled = e.val != 0; apply_clock(); break;
    case 2: core_fdsp = e.freq; apply_clock(); break;
    case 3: glue_comm_set(e.val); break;
    case 4: glue_comm_clear(e.val); break;
    case 5: glue_sem_request(e.val); break;
    case 6: glue_sem_release(e.val); break;
    case 7: glue_set_request(e.idx); break;
    case 8: glue_set_input(e.idx, e.val != 0); break;
    case 9: glue_gsm(e.freq, e.idx, e.val != 0); break;
    case 10: {                                              
        for (unsigned i = 0; i < e.size; i++) {
            size_t off = e.idx + i; size_t w = off / 2; unsigned sh = (off % 2) * 8;
            uint16_t& word = dataw[cfg->shared_base + w];
            word = (word & ~(0xFF << sh)) | (((e.val >> (i*8)) & 0xFF) << sh);
        }
        break; }
    }
}

namespace m65 {
void dsp_select_session_midi(bool midi,DspExecutionMode mode){
                                                                                        
    const bool old_hot=r49_hot;
    const int old_override=r22::execution_override;
    const bool explicit_hybrid=mode==DspExecutionMode::Hybrid&&midi;
    const int selected=mode==DspExecutionMode::Environment?-1:int(explicit_hybrid);
    r22::execution_override=selected;
    r23::execution_override=selected;
    r49_hot=selected<0?(r19::enabled()&&(!r49_policy()||midi)):explicit_hybrid;
    if(r49_hot&&(!old_hot||old_override!=selected))r22::bank_caches.reset();
    if(r22::enabled()){static bool registered=(std::atexit(r22::report),true);(void)registered;}
}
bool dsp_hot_enabled(){return r49_hot;}
uint64_t dsp_dynamic_hits(){return r23::pool.hits;}
bool dsp_init(const uint8_t* p, size_t pl, const uint8_t* d, size_t dl) {
    prog_rom.assign(p, p + pl); data_rom.assign(d, d + dl);
    static bool created = false;
    glue_get_cfg(&cfgs); rom_version = cfgs.rom_version;
    m65mem::g_mmio_base = (uint16_t)cfg->mmio_base; m65mem::g_mmio_size = (uint16_t)cfg->mmio_size;
    m65mem::g_shared_base = (uint16_t)cfg->shared_base; m65mem::g_data_rom_base = (uint16_t)cfg->data_rom_base;
    m65mem::g_y_base = (uint16_t)cfg->y_space_base;
    if (!created) {
        glue_cb_t cbs = { h_set_page, h_set_core_disabled, h_set_irq, h_get_pc, h_data_read, h_data_write, h_ssc, h_time, h_events_changed };
        glue_create(&cbs);
        interp = new Teakra::Interpreter(regs, mem);
        interp->irq_lines = &irq_lines_v;
        created = true;
    }
    if(r22::enabled())r22::bank_caches.reset();
    memset(program, 0, sizeof program); memset(dataw, 0, sizeof dataw);
    active_pbank = active_dbank = SIZE_MAX; irq_lines_v = 0;
    cycles = base_cycles = bus_cycles = 0; base_ns = 0; frequency = 0; icount = 0;
    core_clock_enabled = false; core_fdsp = 0;
    runtime_reset();
    return true;
}
void dsp_set_callbacks(DspPcmCallback pcm, DspIrqCallback irq, void* user) { pcm_cb = pcm; irq_cb = irq; cb_user = user; }
void dsp_apply(const DspEvent& e) { apply_event(e); }
void dsp_run_until(int64_t t) { run_until(t); }
int64_t dsp_now() { return get_time(); }
uint64_t dsp_icount() { return icount; }
struct DspSnapshot {
    Teakra::RegisterState regs;
    struct Page { uint16_t index; std::array<uint16_t,256> words; };
    std::vector<Page> program, data;
    std::vector<uint8_t> bus;
    size_t pbank, dbank; uint8_t irq;
    uint64_t cycles, base_cycles, bus_cycles, icount; int64_t base_ns;
    uint32_t frequency, cur_pc, core_fdsp;
    bool halted, core_disabled, core_clock_enabled;
    bool idle, delay_int, delay_ctx, skip_service;
    int delay_left, delay_hint, slot_override; uint32_t delay_target;
};
                                                                                
                                                                                         
static std::vector<uint16_t> canonical_image(bool prog, size_t bank) {
    std::vector<uint16_t> out(65536,0);
    const auto& rom=prog?prog_rom:data_rom;
    size_t base=prog?cfg->program_rom_base:cfg->data_rom_base;
    size_t page=prog?cfg->program_bank_base:cfg->data_bank_base;
    size_t limit=prog?65536:cfg->shared_base;
    size_t count=prog?cfg->program_bank_count:cfg->data_bank_count;
    size_t fixed=page-base, span=limit-page;
    load_words(out.data()+base,rom.data(),fixed);
    if(bank<count) load_words(out.data()+page,rom.data()+2*(fixed+bank*span),span);
    return out;
}
static void save_pages(std::vector<DspSnapshot::Page>& pages,const uint16_t* actual,bool prog,size_t bank) {
    auto base=canonical_image(prog,bank);
    for(size_t i=0;i<256;++i){
        const uint16_t* src=actual+256*i;
        if(!std::equal(src,src+256,base.data()+256*i)){
            DspSnapshot::Page p{}; p.index=i;std::copy_n(src,256,p.words.begin());pages.push_back(p);
        }
    }
}
static std::vector<uint16_t> restore_pages(const std::vector<DspSnapshot::Page>& pages,bool prog,size_t bank){
    auto result=canonical_image(prog,bank);
    for(const auto& p:pages) std::copy(p.words.begin(),p.words.end(),result.begin()+256*p.index);
    return result;
}
bool dsp_owned_by(const void* user) { return cb_user == user && interp != nullptr; }
std::shared_ptr<const DspSnapshot> dsp_save_snapshot() {
    if (!interp) return {};
    auto s=std::make_shared<DspSnapshot>();
    s->regs=regs; save_pages(s->program,program,true,active_pbank); save_pages(s->data,dataw,false,active_dbank);
    s->bus.resize(glue_snapshot(nullptr,false)); glue_snapshot(s->bus.data(),false);
    s->pbank=active_pbank; s->dbank=active_dbank; s->irq=irq_lines_v;
#define CORE(f) s->f=f;
    CORE(cycles) CORE(base_cycles) CORE(bus_cycles) CORE(icount) CORE(base_ns) CORE(frequency) CORE(cur_pc) CORE(core_fdsp) CORE(halted) CORE(core_disabled) CORE(core_clock_enabled)
#undef CORE
#define IN(f) s->f=interp->f;
    IN(idle) IN(delay_int) IN(delay_ctx) IN(skip_service) IN(delay_left) IN(delay_hint) IN(slot_override) IN(delay_target)
#undef IN
    return s;
}
bool dsp_restore_snapshot(const DspSnapshot& s) {
    if (!interp || s.bus.size()!=glue_snapshot(nullptr,false)) return false;
    auto restored_program=restore_pages(s.program,true,s.pbank); auto restored_data=restore_pages(s.data,false,s.dbank);
    regs=s.regs; std::copy(restored_program.begin(),restored_program.end(),program); std::copy(restored_data.begin(),restored_data.end(),dataw);
    if(r22::enabled())r22::bank_caches.reset();
    active_pbank=s.pbank; active_dbank=s.dbank; irq_lines_v=s.irq;
#define CORE(f) f=s.f;
    CORE(cycles) CORE(base_cycles) CORE(bus_cycles) CORE(icount) CORE(base_ns) CORE(frequency) CORE(cur_pc) CORE(core_fdsp) CORE(halted) CORE(core_disabled) CORE(core_clock_enabled)
#undef CORE
#define IN(f) interp->f=s.f;
    IN(idle) IN(delay_int) IN(delay_ctx) IN(skip_service) IN(delay_left) IN(delay_hint) IN(slot_override) IN(delay_target)
#undef IN
    glue_snapshot(const_cast<uint8_t*>(s.bus.data()),true);
    return true;
}
#ifdef PMB887X_DSP_TESTS
static bool r53_public_equal(Teakra::RegisterState a,Teakra::RegisterState b){
    a.Materialize();b.Materialize();
    if(a.pc!=b.pc){fprintf(stderr,"R53 state mismatch: pc\n");return false;}
    if(a.prpage!=b.prpage){fprintf(stderr,"R53 state mismatch: prpage\n");return false;}
    if(a.cpc!=b.cpc){fprintf(stderr,"R53 state mismatch: cpc\n");return false;}
    if(a.repc!=b.repc){fprintf(stderr,"R53 state mismatch: repc\n");return false;}
    if(a.repcs!=b.repcs){fprintf(stderr,"R53 state mismatch: repcs\n");return false;}
    if(a.rep!=b.rep){fprintf(stderr,"R53 state mismatch: rep\n");return false;}
    if(a.crep!=b.crep){fprintf(stderr,"R53 state mismatch: crep\n");return false;}
    if(a.bcn!=b.bcn){fprintf(stderr,"R53 state mismatch: bcn\n");return false;}
    if(a.lp!=b.lp){fprintf(stderr,"R53 state mismatch: lp\n");return false;}
    if(a.a!=b.a){fprintf(stderr,"R53 state mismatch: a\n");return false;}
    if(a.b!=b.b){fprintf(stderr,"R53 state mismatch: b\n");return false;}
    if(a.a1s!=b.a1s){fprintf(stderr,"R53 state mismatch: a1s\n");return false;}
    if(a.b1s!=b.b1s){fprintf(stderr,"R53 state mismatch: b1s\n");return false;}
    if(a.ccnta!=b.ccnta){fprintf(stderr,"R53 state mismatch: ccnta\n");return false;}
    if(a.sat!=b.sat){fprintf(stderr,"R53 state mismatch: sat\n");return false;}
    if(a.sata!=b.sata){fprintf(stderr,"R53 state mismatch: sata\n");return false;}
    if(a.s!=b.s){fprintf(stderr,"R53 state mismatch: s\n");return false;}
    if(a.sv!=b.sv){fprintf(stderr,"R53 state mismatch: sv\n");return false;}
    if(a.fz!=b.fz){fprintf(stderr,"R53 state mismatch: fz\n");return false;}
    if(a.fm!=b.fm){fprintf(stderr,"R53 state mismatch: fm\n");return false;}
    if(a.fn!=b.fn){fprintf(stderr,"R53 state mismatch: fn\n");return false;}
    if(a.fv!=b.fv){fprintf(stderr,"R53 state mismatch: fv\n");return false;}
    if(a.fe!=b.fe){fprintf(stderr,"R53 state mismatch: fe\n");return false;}
    if(a.fc0!=b.fc0){fprintf(stderr,"R53 state mismatch: fc0\n");return false;}
    if(a.fc1!=b.fc1){fprintf(stderr,"R53 state mismatch: fc1\n");return false;}
    if(a.flm!=b.flm){fprintf(stderr,"R53 state mismatch: flm\n");return false;}
    if(a.fvl!=b.fvl){fprintf(stderr,"R53 state mismatch: fvl\n");return false;}
    if(a.fr!=b.fr){fprintf(stderr,"R53 state mismatch: fr\n");return false;}
    if(a.vtr0!=b.vtr0){fprintf(stderr,"R53 state mismatch: vtr0\n");return false;}
    if(a.vtr1!=b.vtr1){fprintf(stderr,"R53 state mismatch: vtr1\n");return false;}
    if(a.x!=b.x){fprintf(stderr,"R53 state mismatch: x\n");return false;}
    if(a.y!=b.y){fprintf(stderr,"R53 state mismatch: y\n");return false;}
    if(a.hwm!=b.hwm){fprintf(stderr,"R53 state mismatch: hwm\n");return false;}
    if(a.p!=b.p){fprintf(stderr,"R53 state mismatch: p\n");return false;}
    if(a.pe!=b.pe){fprintf(stderr,"R53 state mismatch: pe\n");return false;}
    if(a.ps!=b.ps){fprintf(stderr,"R53 state mismatch: ps\n");return false;}
    if(a.p0h_cbs!=b.p0h_cbs){fprintf(stderr,"R53 state mismatch: p0h_cbs\n");return false;}
    if(a.r!=b.r){fprintf(stderr,"R53 state mismatch: r\n");return false;}
    if(a.mixp!=b.mixp){fprintf(stderr,"R53 state mismatch: mixp\n");return false;}
    if(a.sp!=b.sp){fprintf(stderr,"R53 state mismatch: sp\n");return false;}
    if(a.page!=b.page){fprintf(stderr,"R53 state mismatch: page\n");return false;}
    if(a.pcmhi!=b.pcmhi){fprintf(stderr,"R53 state mismatch: pcmhi\n");return false;}
    if(a.r0b!=b.r0b){fprintf(stderr,"R53 state mismatch: r0b\n");return false;}
    if(a.r1b!=b.r1b){fprintf(stderr,"R53 state mismatch: r1b\n");return false;}
    if(a.r4b!=b.r4b){fprintf(stderr,"R53 state mismatch: r4b\n");return false;}
    if(a.r7b!=b.r7b){fprintf(stderr,"R53 state mismatch: r7b\n");return false;}
    if(a.stepi!=b.stepi){fprintf(stderr,"R53 state mismatch: stepi\n");return false;}
    if(a.stepj!=b.stepj){fprintf(stderr,"R53 state mismatch: stepj\n");return false;}
    if(a.modi!=b.modi){fprintf(stderr,"R53 state mismatch: modi\n");return false;}
    if(a.modj!=b.modj){fprintf(stderr,"R53 state mismatch: modj\n");return false;}
    if(a.stepi0!=b.stepi0){fprintf(stderr,"R53 state mismatch: stepi0\n");return false;}
    if(a.stepj0!=b.stepj0){fprintf(stderr,"R53 state mismatch: stepj0\n");return false;}
    if(a.stepib!=b.stepib){fprintf(stderr,"R53 state mismatch: stepib\n");return false;}
    if(a.stepjb!=b.stepjb){fprintf(stderr,"R53 state mismatch: stepjb\n");return false;}
    if(a.modib!=b.modib){fprintf(stderr,"R53 state mismatch: modib\n");return false;}
    if(a.modjb!=b.modjb){fprintf(stderr,"R53 state mismatch: modjb\n");return false;}
    if(a.stepi0b!=b.stepi0b){fprintf(stderr,"R53 state mismatch: stepi0b\n");return false;}
    if(a.stepj0b!=b.stepj0b){fprintf(stderr,"R53 state mismatch: stepj0b\n");return false;}
    if(a.m!=b.m){fprintf(stderr,"R53 state mismatch: m\n");return false;}
    if(a.br!=b.br){fprintf(stderr,"R53 state mismatch: br\n");return false;}
    if(a.stp16!=b.stp16){fprintf(stderr,"R53 state mismatch: stp16\n");return false;}
    if(a.cmd!=b.cmd){fprintf(stderr,"R53 state mismatch: cmd\n");return false;}
    if(a.epi!=b.epi){fprintf(stderr,"R53 state mismatch: epi\n");return false;}
    if(a.epj!=b.epj){fprintf(stderr,"R53 state mismatch: epj\n");return false;}
    if(a.arstep!=b.arstep){fprintf(stderr,"R53 state mismatch: arstep\n");return false;}
    if(a.arpstepi!=b.arpstepi){fprintf(stderr,"R53 state mismatch: arpstepi\n");return false;}
    if(a.arpstepj!=b.arpstepj){fprintf(stderr,"R53 state mismatch: arpstepj\n");return false;}
    if(a.aroffset!=b.aroffset){fprintf(stderr,"R53 state mismatch: aroffset\n");return false;}
    if(a.arpoffseti!=b.arpoffseti){fprintf(stderr,"R53 state mismatch: arpoffseti\n");return false;}
    if(a.arpoffsetj!=b.arpoffsetj){fprintf(stderr,"R53 state mismatch: arpoffsetj\n");return false;}
    if(a.arrn!=b.arrn){fprintf(stderr,"R53 state mismatch: arrn\n");return false;}
    if(a.arprni!=b.arprni){fprintf(stderr,"R53 state mismatch: arprni\n");return false;}
    if(a.arprnj!=b.arprnj){fprintf(stderr,"R53 state mismatch: arprnj\n");return false;}
    if(a.ip!=b.ip){fprintf(stderr,"R53 state mismatch: ip\n");return false;}
    if(a.ipv!=b.ipv){fprintf(stderr,"R53 state mismatch: ipv\n");return false;}
    if(a.im!=b.im){fprintf(stderr,"R53 state mismatch: im\n");return false;}
    if(a.imv!=b.imv){fprintf(stderr,"R53 state mismatch: imv\n");return false;}
    if(a.ic!=b.ic){fprintf(stderr,"R53 state mismatch: ic\n");return false;}
    if(a.nimc!=b.nimc){fprintf(stderr,"R53 state mismatch: nimc\n");return false;}
    if(a.ie!=b.ie){fprintf(stderr,"R53 state mismatch: ie\n");return false;}
    if(a.ou!=b.ou){fprintf(stderr,"R53 state mismatch: ou\n");return false;}
    if(a.iu!=b.iu){fprintf(stderr,"R53 state mismatch: iu\n");return false;}
    if(a.ext!=b.ext){fprintf(stderr,"R53 state mismatch: ext\n");return false;}
    if(a.mod0_unk_const!=b.mod0_unk_const){fprintf(stderr,"R53 state mismatch: mod0_unk_const\n");return false;}
    for(size_t k=0;k<a.bkrep_stack.size();++k){const auto& x=a.bkrep_stack[k];const auto& y=b.bkrep_stack[k];if(x.start!=y.start||x.end!=y.end||x.lc!=y.lc)return false;}
    return true;
}
static bool r53_register_equal(const Teakra::RegisterState& a,const Teakra::RegisterState& b){
    if(!r53_public_equal(a,b))return false;
    auto x=a,y=b;x.ShadowRestore();y.ShadowRestore();if(!r53_public_equal(x,y))return false;
    x=a;y=b;x.ShadowSwap();y.ShadowSwap();return r53_public_equal(x,y);
}
bool dsp_test_equal_snapshot(const DspSnapshot& a,const DspSnapshot& b){
    if(!r53_register_equal(a.regs,b.regs))return false;
    auto same_pages=[](const auto& x,const auto& y){if(x.size()!=y.size())return false;for(size_t i=0;i<x.size();++i)if(x[i].index!=y[i].index||x[i].words!=y[i].words)return false;return true;};
    if(!same_pages(a.program,b.program)||!same_pages(a.data,b.data)){fprintf(stderr,"R53 memory mismatch\n");return false;}
    if(a.bus!=b.bus){fprintf(stderr,"R53 bus mismatch\n");return false;}
    if(a.pbank!=b.pbank){fprintf(stderr,"R53 state mismatch: pbank\n");return false;}
    if(a.dbank!=b.dbank){fprintf(stderr,"R53 state mismatch: dbank\n");return false;}
    if(a.irq!=b.irq){fprintf(stderr,"R53 state mismatch: irq\n");return false;}
    if(a.cycles!=b.cycles){fprintf(stderr,"R53 state mismatch: cycles\n");return false;}
    if(a.base_cycles!=b.base_cycles){fprintf(stderr,"R53 state mismatch: base_cycles\n");return false;}
    if(a.bus_cycles!=b.bus_cycles){fprintf(stderr,"R53 state mismatch: bus_cycles\n");return false;}
    if(a.icount!=b.icount){fprintf(stderr,"R53 state mismatch: icount\n");return false;}
    if(a.base_ns!=b.base_ns){fprintf(stderr,"R53 state mismatch: base_ns\n");return false;}
    if(a.frequency!=b.frequency){fprintf(stderr,"R53 state mismatch: frequency\n");return false;}
    if(a.cur_pc!=b.cur_pc){fprintf(stderr,"R53 state mismatch: cur_pc\n");return false;}
    if(a.core_fdsp!=b.core_fdsp){fprintf(stderr,"R53 state mismatch: core_fdsp\n");return false;}
    if(a.halted!=b.halted){fprintf(stderr,"R53 state mismatch: halted\n");return false;}
    if(a.core_disabled!=b.core_disabled){fprintf(stderr,"R53 state mismatch: core_disabled\n");return false;}
    if(a.core_clock_enabled!=b.core_clock_enabled){fprintf(stderr,"R53 state mismatch: core_clock_enabled\n");return false;}
    if(a.idle!=b.idle){fprintf(stderr,"R53 state mismatch: idle\n");return false;}
    if(a.delay_int!=b.delay_int){fprintf(stderr,"R53 state mismatch: delay_int\n");return false;}
    if(a.delay_ctx!=b.delay_ctx){fprintf(stderr,"R53 state mismatch: delay_ctx\n");return false;}
    if(a.skip_service!=b.skip_service){fprintf(stderr,"R53 state mismatch: skip_service\n");return false;}
    if(a.delay_left!=b.delay_left){fprintf(stderr,"R53 state mismatch: delay_left\n");return false;}
    if(a.delay_hint!=b.delay_hint){fprintf(stderr,"R53 state mismatch: delay_hint\n");return false;}
    if(a.slot_override!=b.slot_override){fprintf(stderr,"R53 state mismatch: slot_override\n");return false;}
    if(a.delay_target!=b.delay_target){fprintf(stderr,"R53 state mismatch: delay_target\n");return false;}
    return true;
}
#endif
size_t dsp_snapshot_bytes(const DspSnapshot& s) { return sizeof(s)+s.bus.capacity()+(s.program.capacity()+s.data.capacity())*sizeof(DspSnapshot::Page); }

}
