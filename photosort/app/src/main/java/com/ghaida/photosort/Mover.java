package com.ghaida.photosort;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Puts photos in their albums and can undo the last run. Never overwrites a file. */
final class Mover {
    interface Progress { void at(int done); }
    static final class Result { int moved, copied, skipped, failed; List<String> changed = new ArrayList<>(); }

    private final File albums, undoDir;
    Mover(File pictures, File undoDir) { albums = pictures; this.undoDir = undoDir; undoDir.mkdirs(); }

    File album(int cat) { return new File(albums, Photo.NAMES[cat]); }
    boolean sorted(String path) {
        for (int i = 0; i < Photo.OTHER; i++) if (path.startsWith(album(i).getPath() + "/")) return true;
        return false;
    }
    /** WhatsApp and other apps lose a photo that is moved out of their own folder, so those are copied. */
    static boolean appOwned(String path) { return path.contains("/Android/") || path.contains("/WhatsApp"); }

    Result run(List<Photo> list, boolean copyAll, Progress pr) throws IOException {
        Result r = new Result();
        int n = 0;
        File log = new File(undoDir, System.currentTimeMillis() + ".txt");
        try (FileOutputStream out = new FileOutputStream(log)) {
            for (Photo p : list) {
                pr.at(n++);
                if (p.cat < 0 || p.cat >= Photo.OTHER) continue;
                File from = new File(p.path), dir = album(p.cat);
                boolean copy = copyAll || appOwned(p.path);
                try {
                    dir.mkdirs();
                    File to = new File(dir, from.getName());
                    if (copy && to.exists() && to.length() == from.length()) { r.skipped++; continue; }
                    to = free(to);
                    out.write(((copy ? "C" : "M") + "\t" + from + "\t" + to + "\t" + from.length() + "\n").getBytes(StandardCharsets.UTF_8));
                    out.getFD().sync();
                    if (copy) {
                        try { Files.copy(from.toPath(), to.toPath(), StandardCopyOption.COPY_ATTRIBUTES); }
                        catch (IOException e) { to.delete(); throw e; }
                        r.copied++;
                    } else {
                        if (!from.renameTo(to)) throw new IOException();
                        r.moved++;
                        r.changed.add(from.getPath());
                    }
                    r.changed.add(to.getPath());
                } catch (IOException | RuntimeException e) { r.failed++; }
            }
        }
        if (r.moved + r.copied == 0) log.delete();
        return r;
    }
    private static File free(File f) {
        String n = f.getName();
        int dot = n.lastIndexOf('.');
        String a = dot > 0 ? n.substring(0, dot) : n, b = dot > 0 ? n.substring(dot) : "";
        for (int i = 1; f.exists(); i++) f = new File(f.getParentFile(), a + " (" + i + ")" + b);
        return f;
    }
    private File last() {
        File[] a = undoDir.listFiles();
        if (a == null || a.length == 0) return null;
        Arrays.sort(a);
        return a[a.length - 1];
    }
    boolean canUndo() { return last() != null; }

    Result undo(Progress pr) throws IOException {
        Result r = new Result();
        File log = last();
        if (log == null) return r;
        int n = 0;
        for (String line : Files.readAllLines(log.toPath(), StandardCharsets.UTF_8)) {
            pr.at(n++);
            String[] s = line.split("\t");
            if (s.length != 4) continue;
            File from = new File(s[1]), to = new File(s[2]);
            if (!to.exists()) continue;
            boolean ok;
            if (s[0].equals("C")) ok = from.exists() && to.length() == Long.parseLong(s[3]) && to.delete();
            else { from.getParentFile().mkdirs(); ok = !from.exists() && to.renameTo(from); }
            if (ok) { r.moved++; r.changed.add(from.getPath()); r.changed.add(to.getPath()); } else r.failed++;
        }
        for (int i = 0; i < Photo.OTHER; i++) album(i).delete(); // only succeeds when empty
        if (r.failed == 0) log.delete();
        else log.renameTo(new File(undoDir, "0-" + log.getName()));
        return r;
    }
}
