package com.jaber.fastcopy;

import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import java.io.*;
import java.util.*;

/** USB drive through Android's folder permission; reads and writes still use a raw descriptor. */
final class SafNode implements Node {
    private static final String[] COLS = {
        Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
        Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED };
    private final ContentResolver cr;
    private final Uri uri;
    private final String name;
    private final boolean dir;
    private final long size, time;

    private SafNode(ContentResolver cr, Uri uri, String name, boolean dir, long size, long time) {
        this.cr = cr; this.uri = uri; this.name = name; this.dir = dir; this.size = size; this.time = time;
    }
    static SafNode root(ContentResolver cr, Uri tree, String label) {
        Uri u = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
        return new SafNode(cr, u, label, true, 0, 0);
    }
    public String id() { return uri.toString(); }
    public String name() { return name; }
    public boolean isDir() { return dir; }
    public long size() { return size; }
    public long time() { return time; }
    public List<Node> list() throws IOException {
        Uri kids = DocumentsContract.buildChildDocumentsUriUsingTree(uri, DocumentsContract.getDocumentId(uri));
        List<Node> r = new ArrayList<>();
        try (Cursor c = cr.query(kids, COLS, null, null, null)) {
            if (c == null) throw new IOException("لا يمكن قراءة المجلد");
            while (c.moveToNext()) {
                r.add(new SafNode(cr, DocumentsContract.buildDocumentUriUsingTree(uri, c.getString(0)),
                    c.getString(1), Document.MIME_TYPE_DIR.equals(c.getString(2)), c.getLong(3), c.getLong(4)));
            }
        } catch (RuntimeException e) {
            throw new IOException("الذاكرة الخارجية غير متاحة", e);
        }
        return r;
    }
    private Node make(String mime, String n, boolean d) throws IOException {
        Uri u = DocumentsContract.createDocument(cr, uri, mime, n);
        if (u == null) throw new IOException(d ? "تعذّر إنشاء المجلد" : "تعذّر إنشاء الملف");
        return new SafNode(cr, u, n, d, 0, 0);
    }
    public Node mkdir(String n) throws IOException { return make(Document.MIME_TYPE_DIR, n, true); }
    public Node createFile(String n) throws IOException { return make("application/octet-stream", n, false); }
    public Node rename(String n) throws IOException {
        Uri u = DocumentsContract.renameDocument(cr, uri, n);
        return new SafNode(cr, u == null ? uri : u, n, dir, size, time);
    }
    public void delete() throws IOException {
        if (!DocumentsContract.deleteDocument(cr, uri)) throw new IOException("تعذّر الحذف");
    }
    public void setTime(long t) { }
    public String clean(String n) {
        StringBuilder b = new StringBuilder(n.length());
        for (char c : n.toCharArray())
            b.append(c < 0x20 || c == 0x7f || "\"*/:<>?\\|".indexOf(c) >= 0 ? '_' : c);
        return b.toString();
    }
    private ParcelFileDescriptor open(String mode) throws IOException {
        ParcelFileDescriptor p = cr.openFileDescriptor(uri, mode);
        if (p == null) throw new IOException("تعذّر فتح الملف");
        return p;
    }
    public FileInputStream openRead() throws IOException {
        return new ParcelFileDescriptor.AutoCloseInputStream(open("r"));
    }
    public FileOutputStream openWrite() throws IOException {
        return new ParcelFileDescriptor.AutoCloseOutputStream(open("w"));
    }
}
