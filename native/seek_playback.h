#pragma once
#include "exact_seek.h"
#include <atomic>
#include <climits>
namespace m65 {
                                                                          
                                                                           
                                                                                
class SeekPlayback {
    Player& p_;
    std::unique_ptr<ExactSeek> seek_;
    std::vector<uint8_t> file_;
    bool active_=false;
    std::atomic<uint64_t> epoch_{0};
public:
    explicit SeekPlayback(Player& p):p_(p){}
    void invalidate(uint64_t e) noexcept { epoch_.store(e,std::memory_order_release); }
    void clear() { seek_.reset(); std::vector<uint8_t>().swap(file_); active_=false; }
    int start(std::vector<uint8_t> file, size_t budget=8*1024*1024) {
        clear();
        int result=p_.load(file.data(),file.size());
        if(result) return result;
        file_=std::move(file); active_=true;
                                                                             
                                                                                
        try { seek_=std::make_unique<ExactSeek>(p_,uint64_t(p_.rate())*2,budget); }
        catch(const std::runtime_error&) { seek_.reset(); }
        catch(const std::bad_alloc&) { seek_.reset(); }
        return 0;
    }
    bool active()const{return active_;}
    size_t bytes()const{return seek_?seek_->bytes():0;}
    size_t count()const{return seek_?seek_->count():0;}
    size_t render(int16_t* out,size_t n) {
        if(!active_)throw std::logic_error("no playback owner");
        return seek_?seek_->render(out,n):p_.render(out,n);
    }
                                                               
    int64_t seek(uint64_t target,uint64_t epoch) {
        auto cancelled=[&]{return epoch_.load(std::memory_order_acquire)!=epoch;};
        if(!active_||target>uint64_t(INT64_MAX))return -2;
        if(cancelled())return -1;
        if(seek_) {
            auto r=seek_->seek(target,cancelled);
            if(r==ExactSeek::Result::cancelled||cancelled())return -1;
            if(r==ExactSeek::Result::error)return -2;
        } else {
            if(p_.position_samples()>target&&p_.load(file_.data(),file_.size()))return -2;
            int16_t scratch[4096];
            while(p_.position_samples()<target) {
                if(cancelled())return -1;
                size_t want=static_cast<size_t>(std::min<uint64_t>(4096,target-p_.position_samples()));
                size_t n=p_.render(scratch,want);
                if(p_.last_error())return -2;
                if(n<want)break;
            }
        }
        if(cancelled())return -1;
        return p_.last_error()?-2:static_cast<int64_t>(p_.position_samples());
    }
    bool finished()const{return p_.finished();}
};
}
