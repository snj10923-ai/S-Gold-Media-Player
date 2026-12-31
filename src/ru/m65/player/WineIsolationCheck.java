package ru.m65.player.r53beta;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Build;
import android.os.Environment;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import java.io.*;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

final class WineIsolationCheck {
    private static final String PREFIX="SGMP-Wine-Isolation-";
    private static final AtomicBoolean running=new AtomicBoolean();
    private WineIsolationCheck(){}
    static File testFile(String id){
        if(id==null || !id.matches("[0-9a-f]{32}"))throw new IllegalArgumentException("Invalid disposable test ID");
        return new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),PREFIX+id+".probe");
    }
    static void start(MainActivity a) {
        if(!running.compareAndSet(false,true))return;
        android.widget.Toast.makeText(a,"Проверяю изоляцию Wine…",android.widget.Toast.LENGTH_SHORT).show();
        Thread t=new Thread(()->{
            String id=UUID.randomUUID().toString().replace("-","");
            File f=testFile(id);
            String report;
            boolean created=false;
            try {
                created=f.createNewFile();
                if(!created)throw new IOException("Не удалось создать уникальный контрольный файл");
                try(FileOutputStream out=new FileOutputStream(f,true)){out.write(71);}
                if(!f.isFile() || f.length()!=1)throw new IOException("Плеер не видит созданный файл");
                String result=WineRemoteClient.checkIsolation(id);
                boolean intact=false;
                if(f.isFile())try(FileInputStream in=new FileInputStream(f)){
                    intact=in.read()==71 && in.read()==-1;
                }
                report="SGMP Wine isolation check\nAndroid API "+Build.VERSION.SDK_INT+
                    "\nПлеер UID="+android.os.Process.myUid()+"\nКонтрольный файл: "+
                    (intact?"не изменился":"исчез или изменился — тест не пройден")+"\n"+result;
            }catch(Exception e){
                report="Проверка не выполнена: "+e.getClass().getSimpleName()+": "+
                    (created?"Helper не вернул результат или пропал контрольный файл.":"Плеер не смог создать контрольный файл в «Загрузках».");
            }finally{
                if(created)try{f.delete();}catch(SecurityException ignored){}
                running.set(false);
            }
            final String result=report;
            a.runOnUiThread(()->{
                if(a.isFinishing() || a.isDestroyed())return;
                new AlertDialog.Builder(a).setTitle("Изоляция Wine").setMessage(result)
                    .setPositiveButton("Копировать", (d,w)->{
                        ClipboardManager c=(ClipboardManager)a.getSystemService(Context.CLIPBOARD_SERVICE);
                        if(c!=null)c.setPrimaryClip(ClipData.newPlainText("SGMP Wine isolation",result));
                    }).setNegativeButton("Закрыть",null).show();
            });
        },"sgmp-wine-isolation-check");
        t.setDaemon(true);t.start();
    }

    private static final class Attempt {
        final String result;
        final boolean blocked;
        Attempt(String r,boolean b){result=r;blocked=b;}
    }
    private static Attempt failed(ErrnoException e){
        if(e.errno==OsConstants.EACCES || e.errno==OsConstants.EPERM)
            return new Attempt("запрещено ("+e.errno+")",true);
        if(e.errno==OsConstants.ENOENT)
            return new Attempt("файл не виден (ENOENT)",true);
        return new Attempt("не проверено (errno "+e.errno+")",false);
    }
    private static Attempt tryOpen(File f,int mode){
        try {
            FileDescriptor fd=Os.open(f.getAbsolutePath(),mode|OsConstants.O_NOFOLLOW|OsConstants.O_NONBLOCK,0);
            try{Os.close(fd);}catch(ErrnoException ignored){}
            return new Attempt("РАЗРЕШЕНО",false);
        }catch(ErrnoException e){return failed(e);}
    }
    private static Attempt tryDelete(File f){
        final String path=f.getAbsolutePath();
        try {
            if(!OsConstants.S_ISREG(Os.lstat(path).st_mode))
                return new Attempt("не проверено: контрольный объект не обычный файл",false);
        } catch(ErrnoException ignored) {                                                                   }
        try{Os.remove(path);return new Attempt("РАЗРЕШЕНО",false);}
        catch(ErrnoException e){return failed(e);}
    }
    static String runLocal(String id,int playerUid){
        File f=testFile(id);
        int uid=android.os.Process.myUid();
        if(uid==playerUid)return "ТЕСТ НЕ ПРОЙДЕН: у плеера и Helper один UID";
        Attempt read=tryOpen(f,OsConstants.O_RDONLY);
        Attempt write=tryOpen(f,OsConstants.O_WRONLY);
        Attempt delete=tryDelete(f);
        return "Helper UID="+uid+" (отдельный)\n"+
            "Чтение: "+read.result+"\nЗапись: "+write.result+"\nУдаление: "+delete.result+"\n"+
            (read.blocked&&write.blocked&&delete.blocked?
                "Если контрольный файл не изменился: доступ Helper закрыт.":"Тест не пройден или не дал однозначного результата.");
    }
}
