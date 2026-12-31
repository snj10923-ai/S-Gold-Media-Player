package ru.m65.player.r53beta;

import android.content.Context;
import android.hardware.camera2.*;
import android.os.*;
import android.util.Log;

                                                                        
final class TorchEffects {
    private final CameraManager manager;
    private final HandlerThread thread = new HandlerThread("SGMP-torch");
    private final Handler handler;
    private String id;
    private boolean owned, pending, requested, closed, available, externalOn;
    private long sent, lastOff;
    private volatile boolean desired, enabled;
    private volatile long changed;
    private long onMs=40, offMs=40;
    private final Runnable tick = new Runnable(){ public void run(){ apply(); }};
    private final CameraManager.TorchCallback callback = new CameraManager.TorchCallback(){
        @Override public void onTorchModeChanged(String camera, boolean on){
            if (!camera.equals(id)) return;
            available=true;
            externalOn=on && !owned;
            if (pending && on==requested) {
                long elapsed=Math.max(1, SystemClock.uptimeMillis()-sent);
                if(on) onMs=(3*onMs+elapsed)/4; else offMs=(3*offMs+elapsed)/4;
                AppDiagnostics.d("SGMP-torch", "callback latency on="+onMs+" off="+offMs+" ms");
                pending=false;
            }
            if(!on){owned=false;lastOff=SystemClock.uptimeMillis();}
            apply();
        }
        @Override public void onTorchModeUnavailable(String camera){if(camera.equals(id)){available=false;pending=false;owned=false;}}
    };
    TorchEffects(Context context){
        manager=(CameraManager)context.getSystemService(Context.CAMERA_SERVICE);
        thread.start(); handler=new Handler(thread.getLooper());
        handler.post(new Runnable(){public void run(){
            try { if(manager==null)return; for(String camera:manager.getCameraIdList()){
                CameraCharacteristics c=manager.getCameraCharacteristics(camera);
                if(Boolean.TRUE.equals(c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE)) && Integer.valueOf(CameraCharacteristics.LENS_FACING_BACK).equals(c.get(CameraCharacteristics.LENS_FACING))){id=camera;break;}
            } if(id!=null)manager.registerTorchCallback(callback,handler); }
            catch(Exception e){Log.w("SGMP-torch","Unavailable",e);}
        }});
    }
    void update(boolean enable, boolean on){
        if(enabled==enable && desired==on)return;
        changed=SystemClock.uptimeMillis(); desired=on; enabled=enable;
        handler.removeCallbacks(tick);handler.post(tick);
    }
    private void apply(){
        if(closed || id==null)return;
        long now=SystemClock.uptimeMillis();
        boolean want=enabled && desired;
        if(!want){if(owned && (!pending || requested)) command(false);return;}
        if(!available || externalOn || owned || pending)return;
        long guard=Math.max(100,Math.min(500,onMs+offMs));
        if(now-changed<guard || now-lastOff<guard){handler.removeCallbacks(tick);handler.postDelayed(tick,Math.max(1,Math.max(guard-(now-changed),guard-(now-lastOff))));return;}
        if(now-changed>guard*3)return;
        command(true);
    }
    private void command(boolean on){
        try {sent=SystemClock.uptimeMillis();manager.setTorchMode(id,on);owned=on || owned;pending=true;requested=on;}
        catch(Exception e){pending=false;Log.w("SGMP-torch","Command failed",e);}
    }
    void close(){enabled=false;desired=false;handler.removeCallbacks(tick);handler.post(new Runnable(){public void run(){if(owned)command(false);closed=true;try{if(id!=null)manager.unregisterTorchCallback(callback);}catch(Exception ignored){}thread.quitSafely();}});}
}
