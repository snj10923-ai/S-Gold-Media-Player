package ru.m65.player.r53beta;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import java.io.OutputStream;

                                                                                                 
final class YamahaDiagnosticExport {
    private YamahaDiagnosticExport() { }
                                                                                 
    static void publishProfile(MainActivity act, java.io.File file) throws java.io.IOException {
        if (Build.VERSION.SDK_INT < 29) {
            java.io.File dir = act.getExternalFilesDir(null);
            if (dir != null) copyProfile(file, new java.io.FileOutputStream(new java.io.File(dir, file.getName())));
            return;
        }
        ContentResolver resolver = act.getContentResolver();
        android.content.SharedPreferences prefs = act.getSharedPreferences("yamaha_profile", 0);
        String saved = prefs.getString("uri", null);
        if (saved != null) {
            try {
                OutputStream out = resolver.openOutputStream(Uri.parse(saved), "wt");
                if (out != null) { copyProfile(file,out); return; }
            } catch (Exception stale) {                                                 }
            prefs.edit().remove("uri").apply();
        }
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, file.getName());
        v.put(MediaStore.MediaColumns.MIME_TYPE, "text/plain");
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/");
        v.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,v);
        if (uri == null) throw new java.io.IOException("profile Downloads insert failed");
        try {
            OutputStream out = resolver.openOutputStream(uri,"wt");
            if (out == null) throw new java.io.IOException("profile Downloads stream unavailable");
            copyProfile(file,out);
            v.clear(); v.put(MediaStore.MediaColumns.IS_PENDING,0);
            if (resolver.update(uri,v,null,null)!=1) throw new java.io.IOException("profile publication failed");
            prefs.edit().putString("uri",uri.toString()).apply();
        } catch (Exception e) {
            try { resolver.delete(uri,null,null); } catch (Exception ignored) { }
            throw new java.io.IOException("profile publication failed",e);
        }
    }
    private static void copyProfile(java.io.File file, OutputStream output) throws java.io.IOException {
        try (OutputStream out=output; java.io.FileInputStream in=new java.io.FileInputStream(file)) {
            byte[] buf=new byte[16384]; int n;
            while((n=in.read(buf))!=-1) out.write(buf,0,n);
        }
    }
    static String copyToDownloads(MainActivity act, String label, String text) {
        if (Build.VERSION.SDK_INT < 29) return null;
        ContentResolver resolver = act.getContentResolver();
        Uri uri = null;
        try {
            String name = "SGMP-Yamaha-" + label + "-" + System.currentTimeMillis() + ".log";
            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            values.put(MediaStore.MediaColumns.MIME_TYPE, "text/plain");
            values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/");
            values.put(MediaStore.MediaColumns.IS_PENDING, 1);
            uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (uri == null) return null;
            try (OutputStream out = resolver.openOutputStream(uri, "w")) {
                if (out == null) throw new java.io.IOException("Downloads output stream unavailable");
                out.write(text.getBytes("UTF-8"));
            }
            values.clear();
            values.put(MediaStore.MediaColumns.IS_PENDING, 0);
            if (resolver.update(uri, values, null, null) != 1)
                throw new java.io.IOException("Downloads publication failed");
            return "Download/" + name;
        } catch (Exception e) {
            if (uri != null) try { resolver.delete(uri, null, null); } catch (Exception ignored) { }
            AppDiagnostics.i("SGMP-Yamaha", "Downloads export unavailable: " + e);
            return null;
        }
    }
}
