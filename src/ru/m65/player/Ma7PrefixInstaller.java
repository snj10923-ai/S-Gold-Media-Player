package ru.m65.player.r53beta;

import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.UUID;

                                                                             
                                                                               
final class Ma7PrefixInstaller {
    private static final String VERSION = "ma7-linked-prefix-v2";
    private static final String WARM_EXECUTABLE = "drive_c/atsma7/sgmp_ma7_warm_worker.exe";
    private Ma7PrefixInstaller() { }

    static File ensure(File root) throws IOException {
        final File home = new File(root, "home/xuser");
        final File source = new File(home, ".wine");
        final File destination = new File(home, ".wine-ma7");
        if (!new File(source, "system.reg").isFile()
                || !new File(source, WARM_EXECUTABLE).isFile())
            throw new IOException("MA-7 prefix source is incomplete");
        if (ready(source, destination)) return destination;
        File stage = new File(home, ".wine-ma7.installing-" + UUID.randomUUID().toString());
        File old = null;
        try {
            cloneTree(source, stage, "");
            try (FileOutputStream stream = new FileOutputStream(new File(stage, ".sgmp-prefix-ready"))) {
                stream.write(VERSION.getBytes("US-ASCII"));
            }
            if (!ready(source, stage)) throw new IOException("staged MA-7 prefix validation failed");
            if (destination.exists()) {
                old = new File(home, ".wine-ma7.previous-" + UUID.randomUUID().toString());
                if (!destination.renameTo(old)) throw new IOException("cannot preserve previous MA-7 prefix");
            }
            if (!stage.renameTo(destination)) {
                if (old != null) old.renameTo(destination);
                throw new IOException("cannot publish isolated MA-7 prefix");
            }
            if (old != null) { deleteTree(old); old=null; }
            return destination;
        } finally {
            deleteTree(stage);
        }
    }

    private static boolean ready(File src, File dst) {
        if (!new File(dst, "system.reg").isFile()
                || !new File(dst, ".sgmp-prefix-ready").isFile()
                || !new File(dst, WARM_EXECUTABLE).isFile()) return false;
        try {
            byte[] marker = new byte[VERSION.length()+1];
            int n;
            try (FileInputStream in = new FileInputStream(new File(dst, ".sgmp-prefix-ready"))) {
                n = in.read(marker);
            }
            if (n != VERSION.length() || !VERSION.equals(new String(marker,0,n,"US-ASCII"))) return false;
            StructStat a=Os.stat(new File(src,WARM_EXECUTABLE).getAbsolutePath());
            StructStat b=Os.stat(new File(dst,WARM_EXECUTABLE).getAbsolutePath());
            return a.st_dev==b.st_dev && a.st_ino==b.st_ino;
        } catch (Exception notReady) { return false; }
    }

    private static boolean mutable(String name) {
        return name.equals("system.reg") || name.equals("user.reg")
                || name.equals("userdef.reg") || name.equals(".update-timestamp")
                || name.startsWith("drive_c/users/")
                || name.startsWith("drive_c/windows/temp/")
                || name.startsWith("drive_c/windows/Temp/")
                || name.endsWith("/dsound.dll") || name.endsWith("/mmdevapi.dll")
                || name.endsWith("/winealsa.drv");
    }

    private static void cloneTree(File source, File dest, String relative) throws IOException {
        try {
            StructStat st=Os.lstat(source.getAbsolutePath());
            if (OsConstants.S_ISLNK(st.st_mode)) {
                Os.symlink(Os.readlink(source.getAbsolutePath()),dest.getAbsolutePath());
                return;
            }
            if (OsConstants.S_ISDIR(st.st_mode)) {
                if (!dest.mkdir()) throw new IOException("cannot create prefix directory: " + dest.getName());
                File[] children=source.listFiles();
                if (children==null) throw new IOException("cannot list prefix: " + source);
                for (File child:children) {
                    String next=relative.isEmpty()?child.getName():relative+"/"+child.getName();
                    cloneTree(child,new File(dest,child.getName()),next);
                }
                return;
            }
            if (!OsConstants.S_ISREG(st.st_mode))
                throw new IOException("unexpected Wine prefix file type: " + relative);
            if (mutable(relative)) {
                try (FileInputStream in=new FileInputStream(source);
                     FileOutputStream out=new FileOutputStream(dest)) {
                    byte[] buf=new byte[32768];int n;
                    while ((n=in.read(buf))!=-1) out.write(buf,0,n);
                }
            } else {
                                                                                   
                                                                               
                                                                              
                try {
                    Os.link(source.getAbsolutePath(),dest.getAbsolutePath());
                } catch (ErrnoException hardlinkDenied) {
                    Os.symlink(source.getAbsolutePath(),dest.getAbsolutePath());
                }
            }
        } catch (ErrnoException err) {
            throw new IOException("cannot create linked isolated Wine prefix: " + relative,err);
        }
    }

    private static void deleteTree(File path) {
        try {
            StructStat st=Os.lstat(path.getAbsolutePath());
            if(OsConstants.S_ISDIR(st.st_mode)) {
                File[] children=path.listFiles();
                if(children!=null)for(File child:children)deleteTree(child);
            }
            path.delete();
        } catch (Exception ignored) { }
    }
}
