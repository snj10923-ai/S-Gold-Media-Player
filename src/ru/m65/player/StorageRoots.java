package ru.m65.player.r53beta;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.ArrayList;

                                                                                       
final class StorageRoots {
    private StorageRoots() {}

    static File canonical(File f) {
        if (f == null) return null;
        try { return f.getCanonicalFile(); }
        catch (IOException | SecurityException e) { return f.getAbsoluteFile(); }
    }

                                                                                          
    static File fromAppFiles(File files, String packageName) {
        if (files == null || !"files".equals(files.getName())) return null;
        File pkg = files.getParentFile();
        File data = pkg == null ? null : pkg.getParentFile();
        File android = data == null ? null : data.getParentFile();
        if (pkg == null || !packageName.equals(pkg.getName()) || data == null || !"data".equals(data.getName())
                || android == null || !"Android".equals(android.getName())) return null;
        return canonical(android.getParentFile());
    }

    static boolean contains(File root, File child) {
        File r = canonical(root), c = canonical(child);
        if (r == null || c == null) return false;
        String rp = r.getPath(), cp = c.getPath();
        return cp.equals(rp) || cp.startsWith(rp.endsWith(File.separator) ? rp : rp + File.separator);
    }

    static File containingRoot(List<File> roots, File child) {
        File best = null;
        for (File root : roots) if (contains(root, child)
                && (best == null || root.getPath().length() > best.getPath().length())) best = root;
        return best;
    }

                                                                                        
    static List<File> shortcuts(List<File> roots, File dir) {
        List<File> out = new ArrayList<>();
        File current = containingRoot(roots, dir);
        for (int i = 1; i < roots.size(); i++) {
            File r = roots.get(i);
            if (!r.equals(current)) out.add(r);
        }
        if (!roots.isEmpty() && current != null && !roots.get(0).equals(current))
            out.add(roots.get(0));
        return out;
    }

                                                                                     
    static File parentDirectory(List<File> roots, File dir) {
        File root = containingRoot(roots, dir);
        if (root == null || roots.isEmpty()) return null;
        if (root.equals(dir)) return root.equals(roots.get(0)) ? null : roots.get(0);
        File parent = dir.getParentFile();
        return contains(root, parent) ? parent : root;
    }

    static void addUnique(List<File> roots, File candidate) {
        File root = canonical(candidate);
        if (root != null && !roots.contains(root)) roots.add(root);
    }
}
