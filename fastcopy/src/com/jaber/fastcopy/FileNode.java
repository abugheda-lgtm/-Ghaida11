package com.jaber.fastcopy;

import java.io.*;
import java.util.*;

/** Direct path access: the fastest route. */
final class FileNode implements Node {
    final File f;
    private final boolean dir;
    private final long size, time;

    FileNode(File f) {
        this.f = f;
        dir = f.isDirectory();
        size = dir ? 0 : f.length();
        time = f.lastModified();
    }
    public String id() { return f.getPath(); }
    public String name() { return f.getName(); }
    public boolean isDir() { return dir; }
    public long size() { return size; }
    public long time() { return time; }
    public List<Node> list() throws IOException {
        File[] a = f.listFiles();
        if (a == null) throw new IOException("لا يمكن قراءة المجلد");
        List<Node> r = new ArrayList<>(a.length);
        for (File x : a) r.add(new FileNode(x));
        return r;
    }
    public Node mkdir(String n) throws IOException {
        File x = new File(f, n);
        if (!x.mkdir()) throw new IOException("تعذّر إنشاء المجلد");
        return new FileNode(x);
    }
    public Node createFile(String n) throws IOException {
        File x = new File(f, n);
        if (!x.createNewFile()) throw new IOException("الملف موجود مسبقًا");
        return new FileNode(x);
    }
    public Node rename(String n) throws IOException {
        File x = new File(f.getParentFile(), n);
        if (x.exists() || !f.renameTo(x)) throw new IOException("تعذّرت إعادة التسمية");
        return new FileNode(x);
    }
    public void delete() throws IOException {
        if (!f.delete() && f.exists()) throw new IOException("تعذّر الحذف");
    }
    public void setTime(long t) { if (t > 0) f.setLastModified(t); }
    public String clean(String n) { return n; }
    public FileInputStream openRead() throws IOException { return new FileInputStream(f); }
    public FileOutputStream openWrite() throws IOException { return new FileOutputStream(f); }
}
