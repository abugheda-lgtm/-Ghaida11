package com.ghaida.restore;

import ai.onnxruntime.*;
import android.content.Context;
import java.io.*;
import java.nio.*;
import java.util.Collections;

/** One model. Input and output are RGB planes. */
final class Net implements AutoCloseable {
    private final OrtSession s;
    private final String in;
    private FloatBuffer feed;

    Net(Context c, String name) throws Exception {
        // the runtime reads big models best from a real file
        File f = new File(c.getNoBackupFilesDir(), name);
        long size;
        try (android.content.res.AssetFileDescriptor d = c.getAssets().openFd(name)) { size = d.getLength(); }
        if (f.length() != size) {
            File t = new File(f.getPath() + ".part");
            try (InputStream i = c.getAssets().open(name); OutputStream o = new FileOutputStream(t)) { byte[] b = new byte[1 << 20]; int n; while ((n = i.read(b)) > 0) o.write(b, 0, n); }
            if (!t.renameTo(f)) throw new IOException("تعذّر تجهيز النموذج");
        }
        OrtSession.SessionOptions so = new OrtSession.SessionOptions();
        so.setIntraOpNumThreads(Math.max(2, Math.min(6, Runtime.getRuntime().availableProcessors() - 1)));
        so.setMemoryPatternOptimization(true);
        s = OrtEnvironment.getEnvironment().createSession(f.getPath(), so);
        in = s.getInputNames().iterator().next();
    }
    FloatBuffer feed(int floats) {
        if (feed == null || feed.capacity() != floats) feed = ByteBuffer.allocateDirect(floats * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        return feed;
    }
    interface Use { void of(FloatBuffer out) throws Exception; }
    void run(int w, int h, Use u) throws Exception {
        feed.rewind();
        try (OnnxTensor t = OnnxTensor.createTensor(OrtEnvironment.getEnvironment(), feed, new long[]{1, 3, h, w}); OrtSession.Result r = s.run(Collections.singletonMap(in, t))) {
            u.of(((OnnxTensor) r.get(0)).getFloatBuffer());
        }
    }
    @Override public void close() { try { s.close(); } catch (OrtException ignored) { } }
}
