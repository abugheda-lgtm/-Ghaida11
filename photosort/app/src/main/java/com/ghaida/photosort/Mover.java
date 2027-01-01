package com.ghaida.photosort;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Puts photos in their albums and can undo the last run. Never overwrites a file. */
final class Mover {
    interface Progress { void at(int done); }
    static final class Result { int moved, copied, skipped, failed; List<String> changed = new ArrayList<>(); Set<String> gone = new HashSet<>(); }

    private final File albums, undoDir;
    Mover(File pictures, File undoDir) { albums = pictures; this.undoDir = undoDir; undoDir.mkdirs(); }

    static final class Job {
        final String path, album; final boolean copy;
        Job(String p, String a, boolean c) { path = p; album = a; copy = c; }
    }
    static String safe(String n) {
        String s = n.replaceAll("[\\p{Cntrl}\\\\/:*?\"<>|]", " ").trim();
        while (s.startsWith(".")) s = s.substring(1);
        return s.length() > 60 ? s.substring(0, 60).trim() : s;
    }
    /** Paths of copies made by this app, so they are not listed twice, and folders it filled. */
    private Set<String> lines(String f) {
        try { return new HashSet<>(Files.readAllLines(new File(undoDir.getParentFile(), f).toPath(), StandardCharsets.UTF_8)); }
        catch (IOException e) { return new HashSet<>(); }
    }
    private void note(String f, String line) throws IOException {
        try (FileOutputStream o = new FileOutputStream(new File(undoDir.getParentFile(), f), true)) { o.write((line + "\n").getBytes(StandardCharsets.UTF_8)); }
    }
    Set<String> copies() { return lines("copies.txt"); }
    Set<String> folders() { return lines("folders.txt"); }
    /** WhatsApp and other apps lose a photo that is moved out of their own folder, so those are copied. */
    static boolean appOwned(String path) { return path.contains("/Android/") || path.contains("/WhatsApp"); }

    Result run(List<Job> list, Progress pr) throws IOException {
        Result r = new Result();
        int n = 0;
        File log = new File(undoDir, System.currentTimeMillis() + ".txt");
        Set<String> known = folders();
        try (FileOutputStream out = new FileOutputStream(log)) {
            for (Job p : list) {
                pr.at(n++);
                File from = new File(p.path), dir = new File(albums, safe(p.album));
                boolean copy = p.copy;
                if (dir.equals(from.getParentFile())) { r.skipped++; continue; }
                try {
                    dir.mkdirs();
                    if (known.add(dir.getPath())) note("folders.txt", dir.getPath());
                    File to = new File(dir, from.getName());
                    if (copy && to.exists() && to.length() == from.length()) { r.skipped++; continue; }
                    to = free(to);
                    out.write(((copy ? "C" : "M") + "\t" + from + "\t" + to + "\t" + from.length() + "\n").getBytes(StandardCharsets.UTF_8));
                    out.getFD().sync();
                    if (copy) {
                        note("copies.txt", to.getPath());
                        try { Files.copy(from.toPath(), to.toPath(), StandardCopyOption.COPY_ATTRIBUTES); }
                        catch (IOException e) { to.delete(); throw e; }
                        r.copied++;
                    } else {
                        if (!from.renameTo(to)) throw new IOException();
                        r.moved++;
                        r.gone.add(from.getPath());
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
        for (String d : folders()) new File(d).delete(); // only succeeds when empty
        if (r.failed == 0) log.delete();
        else log.renameTo(new File(undoDir, "0-" + log.getName()));
        return r;
    }
}
