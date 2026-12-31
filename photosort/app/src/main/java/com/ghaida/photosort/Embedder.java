package com.ghaida.photosort;

import ai.onnxruntime.*;
import android.content.Context;
import android.graphics.*;
import com.google.mlkit.vision.face.*;
import java.io.*;
import java.nio.FloatBuffer;
import java.util.Collections;

/** Turns a face into 128 numbers that are close for the same person (SFace, OpenCV Zoo, Apache 2.0). */
final class Embedder implements AutoCloseable {
    private static final int N = 112;
    // right eye, left eye, right and left mouth corner in the model's 112x112 frame
    private static final float[] REF = {38.2946f, 51.6963f, 73.5318f, 51.5014f, 41.5493f, 92.3655f, 70.7299f, 92.2041f};
    private final OrtEnvironment env = OrtEnvironment.getEnvironment();
    private final OrtSession session;
    private final String input;
    private int shown;

    Embedder(Context c) throws IOException, OrtException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        try (InputStream in = c.getAssets().open("face.onnx")) { byte[] b = new byte[1 << 16]; int n; while ((n = in.read(b)) > 0) o.write(b, 0, n); }
        OrtSession.SessionOptions so = new OrtSession.SessionOptions();
        so.setIntraOpNumThreads(1);
        session = env.createSession(o.toByteArray(), so);
        input = session.getInputNames().iterator().next();
    }
    /** Null when the face is too small or turned too far to recognise. */
    byte[] embed(Bitmap b, Face f, float scale) throws OrtException {
        if (f.getBoundingBox().width() * scale < 48 || Math.abs(f.getHeadEulerAngleY()) > 42) return null;
        int[] ids = {FaceLandmark.RIGHT_EYE, FaceLandmark.LEFT_EYE, FaceLandmark.MOUTH_RIGHT, FaceLandmark.MOUTH_LEFT};
        float[] src = new float[8];
        for (int i = 0; i < 4; i++) {
            FaceLandmark l = f.getLandmark(ids[i]);
            if (l == null) return null;
            src[i * 2] = l.getPosition().x * scale;
            src[i * 2 + 1] = l.getPosition().y * scale;
        }
        // whichever way left and right are named, the face must not come out mirrored
        float ex = src[2] - src[0], ey = src[3] - src[1], mx = src[4] + src[6] - src[0] - src[2], my = src[5] + src[7] - src[1] - src[3];
        if (ex * my - ey * mx < 0) for (int i : new int[]{0, 1, 4, 5}) { float t = src[i]; src[i] = src[i + 2]; src[i + 2] = t; }
        Bitmap a = Bitmap.createBitmap(N, N, Bitmap.Config.ARGB_8888);
        new Canvas(a).drawBitmap(b, align(src), new Paint(Paint.FILTER_BITMAP_FLAG));
        if (Classifier.log && shown++ < 12) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            a.compress(Bitmap.CompressFormat.JPEG, 80, o);
            android.util.Log.i("PhotoSort", "CROP " + android.util.Base64.encodeToString(o.toByteArray(), android.util.Base64.NO_WRAP));
        }
        int[] px = new int[N * N];
        a.getPixels(px, 0, N, 0, 0, N, N);
        float[] x = new float[3 * N * N];
        for (int i = 0; i < px.length; i++) {
            x[i] = (px[i] >> 16) & 255;
            x[i + N * N] = (px[i] >> 8) & 255;
            x[i + 2 * N * N] = px[i] & 255;
        }
        try (OnnxTensor t = OnnxTensor.createTensor(env, FloatBuffer.wrap(x), new long[]{1, 3, N, N});
             OrtSession.Result r = session.run(Collections.singletonMap(input, t))) {
            float[] v = ((float[][]) r.get(0).getValue())[0];
            double s = 0;
            for (float q : v) s += q * q;
            s = Math.sqrt(s);
            byte[] out = new byte[v.length];
            for (int i = 0; i < v.length; i++) out[i] = (byte) Math.max(-127, Math.min(127, Math.round(v[i] / s * 254)));
            return out;
        }
    }
    /** Best rotation, scale and shift from the face to the model's frame. */
    private static Matrix align(float[] s) {
        float mx = 0, my = 0, ux = 0, uy = 0;
        for (int i = 0; i < 4; i++) { mx += s[2 * i] / 4; my += s[2 * i + 1] / 4; ux += REF[2 * i] / 4; uy += REF[2 * i + 1] / 4; }
        float a = 0, b = 0, d = 0;
        for (int i = 0; i < 4; i++) {
            float x = s[2 * i] - mx, y = s[2 * i + 1] - my, u = REF[2 * i] - ux, v = REF[2 * i + 1] - uy;
            a += x * u + y * v;
            b += x * v - y * u;
            d += x * x + y * y;
        }
        a /= d; b /= d;
        Matrix m = new Matrix();
        m.setValues(new float[]{a, -b, ux - a * mx + b * my, b, a, uy - b * mx - a * my, 0, 0, 1});
        return m;
    }
    @Override public void close() { try { session.close(); } catch (OrtException ignored) { } }
}
