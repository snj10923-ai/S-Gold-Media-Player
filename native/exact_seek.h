#pragma once
#include "player.h"
#include <algorithm>
#include <functional>
#include <map>
#include <limits>
#include <stdexcept>
#include <new>
namespace m65 {
                                                                              
                                                                                         
class ExactSeek {
    struct Entry { std::shared_ptr<const Player::Snapshot> state; size_t bytes; };
    Player& p_; uint64_t interval_; size_t budget_, bytes_=0;
    std::map<uint64_t,Entry> cache_;
    void checkpoint() {
        uint64_t pos=p_.position_samples();
        if(cache_.count(pos))return;
        auto state=p_.save_state(); if(!state)throw std::runtime_error("snapshot owner");
        size_t bytes=Player::snapshot_bytes(*state);
        if(bytes>budget_){if(pos==0)throw std::runtime_error("initial snapshot exceeds budget");return;}
        while(bytes>budget_-bytes_){
                                                                             
            auto it=cache_.upper_bound(0); if(it==cache_.end())return;
            bytes_-=it->second.bytes;cache_.erase(it);
        }
        cache_.emplace(pos,Entry{std::move(state),bytes});bytes_+=bytes;
    }
public:
    enum class Result { reached, end, cancelled, error };
    ExactSeek(Player& p,uint64_t interval_samples,size_t budget):p_(p),interval_(interval_samples),budget_(budget){
        if(!interval_||p_.position_samples()!=0)throw std::invalid_argument("seek engine requires initial position and nonzero interval");
        checkpoint();
    }
    size_t bytes()const{return bytes_;} size_t count()const{return cache_.size();}
    uint64_t last_origin=0;
    size_t render(int16_t* out,size_t count){
        size_t done=0;
        while(done<count){
            uint64_t pos=p_.position_samples(); uint64_t distance=interval_-pos%interval_;
            size_t want=static_cast<size_t>(std::min<uint64_t>(count-done,distance));
            size_t n=p_.render(out+done,want);done+=n;
            if(n && p_.position_samples()%interval_==0) {
                                                                                 
                                                                               
                try { checkpoint(); } catch(const std::bad_alloc&) {}
            }
            if(n<want)break;
        }
        return done;
    }
    Result seek(uint64_t target,const std::function<bool()>& cancelled={}){
        if(cancelled&&cancelled())return Result::cancelled;
        auto it=cache_.upper_bound(target); if(it==cache_.begin())return Result::error; --it;
        auto current=p_.position_samples();
        if(current>target||current<it->first){if(!p_.restore_state(*it->second.state))return Result::error;}
        last_origin=p_.position_samples();
        int16_t scratch[4096];
        while(p_.position_samples()<target){
            if(cancelled&&cancelled())return Result::cancelled;
            size_t want=static_cast<size_t>(std::min<uint64_t>(4096,target-p_.position_samples()));
            size_t n=render(scratch,want); if(p_.last_error())return Result::error;
            if(n<want)return Result::end;
        }
        return p_.last_error()?Result::error:Result::reached;
    }
};
}
