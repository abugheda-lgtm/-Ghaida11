package com.ghaida.film;

import android.content.Context;
import android.graphics.*;
import android.graphics.Matrix;
import android.opengl.*;
import android.text.*;
import android.view.Surface;
import java.nio.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Draws any moment of the film onto a surface: the screen for the preview, the encoder for the file. */
final class Painter implements AutoCloseable {
    private static final class Pic { Bitmap img, bg; float aspect; boolean title; }
    private static final class Slot { int scene = -1; final int[] tex = new int[2]; float aspect; boolean title; int fbo, out; }

    private final Context c;
    private final Film film;
    private final List<Film.Scene> scenes;
    private final int w, h, detail;
    private final ExecutorService io = Executors.newFixedThreadPool(2);
    private final Map<Integer, Future<Pic>> ahead = new HashMap<>();
    private final Slot[] slots = {new Slot(), new Slot()};
    final AtomicInteger broken = new AtomicInteger();
    private EGLDisplay dpy = EGL14.EGL_NO_DISPLAY;
    private EGLContext ctx = EGL14.EGL_NO_CONTEXT;
    private EGLSurface surf = EGL14.EGL_NO_SURFACE;
    private int scene, mix;
    private final FloatBuffer quad = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer();

    Painter(Context c, Film film, Surface target, int w, int h, boolean record) {
        this.c = c; this.film = film; this.w = w; this.h = h;
        scenes = film.scenes();
        detail = Math.min(3840, Math.round(Math.max(w, h) * 1.15f));
        quad.put(new float[]{-1, -1, 1, -1, -1, 1, 1, 1}).position(0);
        try { init(target, record); } catch (RuntimeException e) { close(); throw e; }
    }
    private void init(Surface target, boolean record) {
        dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        int[] v = new int[2];
        if (!EGL14.eglInitialize(dpy, v, 0, v, 1)) throw new IllegalStateException("EGL");
        int[] at = {EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_RENDERABLE_TYPE, 0x40, // ES 3
            record ? 0x3142 : EGL14.EGL_NONE, 1, EGL14.EGL_NONE};
        EGLConfig[] cfg = new EGLConfig[1];
        if (!EGL14.eglChooseConfig(dpy, at, 0, cfg, 0, 1, v, 0) || v[0] < 1) throw new IllegalStateException("EGL config");
        ctx = EGL14.eglCreateContext(dpy, cfg[0], EGL14.EGL_NO_CONTEXT, new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE}, 0);
        surf = EGL14.eglCreateWindowSurface(dpy, cfg[0], target, new int[]{EGL14.EGL_NONE}, 0);
        if (!EGL14.eglMakeCurrent(dpy, surf, surf, ctx)) throw new IllegalStateException("EGL surface");
        scene = program(Shaders.SCENE);
        mix = program(Shaders.MIX);
        for (Slot s : slots) {
            int[] t = new int[1];
            GLES30.glGenTextures(1, t, 0);
            s.out = t[0];
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, s.out);
            GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, w, h, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null);
            filter(GLES30.GL_LINEAR);
            GLES30.glGenFramebuffers(1, t, 0);
            s.fbo = t[0];
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, s.fbo);
            GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, s.out, 0);
            if (GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) != GLES30.GL_FRAMEBUFFER_COMPLETE) throw new IllegalStateException("framebuffer");
            GLES30.glGenTextures(2, s.tex, 0);
        }
    }
    private static void filter(int min) {
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, min);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE);
    }
    private static int program(String fs) {
        int p = GLES30.glCreateProgram();
        String[] src = {Shaders.VS, fs};
        int[] ok = new int[1];
        for (int i = 0; i < 2; i++) {
            int s = GLES30.glCreateShader(i == 0 ? GLES30.GL_VERTEX_SHADER : GLES30.GL_FRAGMENT_SHADER);
            GLES30.glShaderSource(s, src[i]);
            GLES30.glCompileShader(s);
            GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0);
            if (ok[0] == 0) throw new IllegalStateException("shader: " + GLES30.glGetShaderInfoLog(s));
            GLES30.glAttachShader(p, s);
        }
        GLES30.glBindAttribLocation(p, 0, "p");
        GLES30.glLinkProgram(p);
        GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, ok, 0);
        if (ok[0] == 0) throw new IllegalStateException("link: " + GLES30.glGetProgramInfoLog(p));
        return p;
    }
    private static int u(int p, String n) { return GLES30.glGetUniformLocation(p, n); }

    // ---------- pictures ----------
    private Future<Pic> ask(int i) { return ahead.computeIfAbsent(i, k -> io.submit(() -> load(scenes.get(k)))); }
    private Pic load(Film.Scene s) {
        Pic p = new Pic();
        p.title = s.title;
        Bitmap b;
        try {
            b = ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.getContentResolver(), film.shots.get(s.shot).uri), (d, info, x) -> {
                int iw = info.getSize().getWidth(), ih = info.getSize().getHeight(), m = Math.max(iw, ih), top = s.title ? 400 : detail;
                d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                d.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB));
                if (m > top) d.setTargetSize(Math.max(1, Math.round(iw * (float) top / m)), Math.max(1, Math.round(ih * (float) top / m)));
            });
            if (b.getConfig() != Bitmap.Config.ARGB_8888) b = b.copy(Bitmap.Config.ARGB_8888, false);
        } catch (Exception | OutOfMemoryError e) {
            if (!s.title) broken.incrementAndGet();
            b = Bitmap.createBitmap(16, 9, Bitmap.Config.ARGB_8888);
            b.eraseColor(Color.rgb(20, 20, 24));
        }
        p.bg = soft(b);
        p.img = s.title ? words(film.title) : b;
        p.aspect = p.img.getWidth() / (float) p.img.getHeight();
        return p;
    }
    /** A small, very blurred copy cropped to the film's shape. */
    private Bitmap soft(Bitmap b) {
        int W = 128, H = Math.round(W * h / (float) w);
        Bitmap s = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        float k = Math.max(W / (float) b.getWidth(), H / (float) b.getHeight());
        Matrix m = new Matrix();
        m.setScale(k, k);
        m.postTranslate((W - b.getWidth() * k) / 2, (H - b.getHeight() * k) / 2);
        // shrink in halves first, so that no stray pixels shine through
        Bitmap x = b;
        while (x.getWidth() > 2 * b.getWidth() * k && x.getWidth() > 8 && x.getHeight() > 8) x = Bitmap.createScaledBitmap(x, x.getWidth() / 2, x.getHeight() / 2, true);
        Matrix m2 = new Matrix();
        m2.setScale(b.getWidth() / (float) x.getWidth(), b.getHeight() / (float) x.getHeight());
        m2.postConcat(m);
        new Canvas(s).drawBitmap(x, m2, new Paint(Paint.FILTER_BITMAP_FLAG));
        int[] a = new int[W * H], t = new int[W * H];
        s.getPixels(a, 0, W, 0, 0, W, H);
        for (int i = 0; i < 3; i++) { box(a, t, W, H, 6, false); box(t, a, W, H, 6, true); }
        s.setPixels(a, 0, W, 0, 0, W, H);
        return s;
    }
    private static void box(int[] a, int[] o, int W, int H, int R, boolean vertical) {
        for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) {
            int r = 0, g = 0, b = 0;
            for (int k = -R; k <= R; k++) {
                int q = vertical ? a[Math.max(0, Math.min(H - 1, y + k)) * W + x] : a[y * W + Math.max(0, Math.min(W - 1, x + k))];
                r += (q >> 16) & 255; g += (q >> 8) & 255; b += q & 255;
            }
            int n = 2 * R + 1;
            o[y * W + x] = 0xff000000 | (r / n) << 16 | (g / n) << 8 | b / n;
        }
    }
    private Bitmap words(String text) {
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas k = new Canvas(b);
        TextPaint p = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(Color.WHITE);
        p.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        p.setShadowLayer(h * 0.02f, 0, h * 0.005f, 0xb0000000);
        StaticLayout l = null;
        for (float s = h * 0.13f; s > h * 0.03f; s *= 0.9f) {
            p.setTextSize(s);
            l = StaticLayout.Builder.obtain(text, 0, text.length(), p, Math.round(w * 0.8f)).setAlignment(Layout.Alignment.ALIGN_CENTER).setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_RTL).build();
            if (l.getHeight() < h * 0.6f) break;
        }
        k.translate(w * 0.1f, (h - l.getHeight()) / 2f);
        l.draw(k);
        k.translate(w * 0.4f, l.getHeight() + h * 0.03f);
        Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        line.setColor(0xd0ffffff);
        k.drawRoundRect(-w * 0.07f, 0, w * 0.07f, h * 0.006f, h, h, line);
        return b;
    }
    private Slot slot(int i, int keep) throws Exception {
        for (Slot s : slots) if (s.scene == i) return s;
        Slot s = slots[0].scene == keep ? slots[1] : slots[0];
        Pic p;
        try { p = ask(i).get(); } finally { ahead.remove(i); }
        s.scene = i;
        s.aspect = p.aspect;
        s.title = p.title;
        Bitmap[] bs = {p.img, p.bg};
        for (int k = 0; k < 2; k++) {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, s.tex[k]);
            GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bs[k], 0);
            if (k == 0) GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D);
            filter(k == 0 ? GLES30.GL_LINEAR_MIPMAP_LINEAR : GLES30.GL_LINEAR);
            bs[k].recycle();
        }
        return s;
    }

    // ---------- drawing ----------
    private void scene(Slot s, double since) {
        Film.Scene q = scenes.get(s.scene);
        float outA = w / (float) h, a = s.aspect;
        double life = q.dur + (s.scene > 0 ? scenes.get(s.scene - 1).trans : 0);
        float t = (float) Math.max(0, Math.min(1, since / life));
        boolean cover = s.title || (a >= 1.45f && a < 2.4f);
        float sx = 1, sy = 1;
        if (cover ? a > outA : a < outA) sx = a / outA; else sy = outA / a;
        if (!cover) { sx *= 0.9f; sy *= 0.9f; }
        float zoom = 1, px = 0, py = 0;
        int way = s.scene % 4;
        if (film.motion && !s.title) {
            float amount = cover ? 0.13f : 0.08f;
            zoom = way % 2 == 0 ? 1 + amount * t : 1 + amount * (1 - t);
            if (cover) { // move only inside the spare part of the picture, and keep to the top where faces are
                float fx = 0.5f - 0.5f / (sx * zoom), fy = 0.5f - 0.5f / (sy * zoom), dir = way < 2 ? 1 : -1;
                px = sx > 1.15f ? dir * (2 * t - 1) * fx : dir * fx * 0.7f;
                py = fy * 0.5f;
            }
        } else if (s.title) zoom = 1 + 0.05f * t;
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, s.fbo);
        GLES30.glViewport(0, 0, w, h);
        GLES30.glUseProgram(scene);
        bind(scene, "img", 0, s.tex[0]);
        bind(scene, "bg", 1, s.tex[1]);
        GLES30.glUniform2f(u(scene, "size"), sx, sy);
        GLES30.glUniform3f(u(scene, "cam"), zoom, px, py);
        GLES30.glUniform1f(u(scene, "framed"), cover ? 0 : 1);
        GLES30.glUniform1f(u(scene, "outA"), outA);
        GLES30.glUniform1f(u(scene, "show"), s.title ? (float) Math.min(1, Math.max(0, (since - 0.5) / 1.2)) : 1);
        fill();
    }
    private static void bind(int p, String n, int unit, int tex) {
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit);
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex);
        GLES30.glUniform1i(u(p, n), unit);
    }
    private void fill() {
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0);
        GLES30.glEnableVertexAttribArray(0);
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, quad);
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4);
    }
    /** Paints second t and hands it to the surface. */
    void draw(double t, long stampNs) throws Exception {
        int i = scenes.size() - 1;
        while (i > 0 && scenes.get(i).start > t) i--;
        Film.Scene s = scenes.get(i);
        boolean last = i == scenes.size() - 1;
        double into = t - s.start, p = last ? 0 : Math.max(0, (into - (s.dur - s.trans)) / s.trans);
        for (Iterator<Integer> it = ahead.keySet().iterator(); it.hasNext(); ) { int k = it.next(); if (k < i || k > i + 3) it.remove(); }
        for (int k = i + 1; k <= Math.min(i + 2, scenes.size() - 1); k++) if (slots[0].scene != k && slots[1].scene != k) ask(k);
        GLES30.glDisable(GLES30.GL_BLEND);
        Slot a = slot(i, p > 0 ? i + 1 : -1), b = a;
        scene(a, into + (i > 0 ? scenes.get(i - 1).trans : 0));
        if (p > 0) { b = slot(i + 1, i); scene(b, into - (s.dur - s.trans)); }
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0);
        GLES30.glViewport(0, 0, w, h);
        GLES30.glUseProgram(mix);
        bind(mix, "a", 0, a.out);
        bind(mix, "b", 1, b.out);
        GLES30.glUniform1f(u(mix, "p"), (float) p);
        GLES30.glUniform1i(u(mix, "kind"), s.kind);
        GLES30.glUniform1f(u(mix, "outA"), w / (float) h);
        GLES30.glUniform1i(u(mix, "style"), film.style);
        GLES30.glUniform1f(u(mix, "time"), (float) (t % 600));
        GLES30.glUniform1f(u(mix, "light"), (float) Math.max(0, Math.min(1, Math.min(t / 0.8, (film.length() - t) / 1.5))));
        fill();
        int e = GLES30.glGetError();
        if (e != 0) throw new IllegalStateException("GL " + e);
        if (stampNs >= 0) EGLExt.eglPresentationTimeANDROID(dpy, surf, stampNs);
        if (!EGL14.eglSwapBuffers(dpy, surf)) throw new IllegalStateException("swap");
    }
    @Override public void close() {
        io.shutdownNow();
        if (dpy != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
            if (surf != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(dpy, surf);
            if (ctx != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(dpy, ctx);
            EGL14.eglReleaseThread();
            dpy = EGL14.EGL_NO_DISPLAY;
        }
    }
}
