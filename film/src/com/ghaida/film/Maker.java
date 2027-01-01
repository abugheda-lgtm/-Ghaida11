package com.ghaida.film;

import android.content.*;
import android.media.*;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.util.Log;
import android.view.Surface;
import java.io.IOException;
import java.nio.*;
import java.util.*;

/** Renders the film to an MP4 in Movies. */
final class Maker extends Thread {
    static final String FOLDER = "صانع الأفلام";
    static final int FPS = 30;
    private final Context c;
    private final Film film;
    private final int w, h;
    private final String name;
    volatile double done;      // 0..1
    volatile long leftSeconds = -1;
    volatile boolean cancel, finished;
    volatile String error;
    volatile Uri result;
    volatile int broken;

    private MediaMuxer mux;
    private boolean started;
    private final int[] track = {-1, -1};
    private int tracks;
    private static final class Piece { int t; ByteBuffer b; MediaCodec.BufferInfo i; }
    private final List<Piece> early = new ArrayList<>();

    Maker(Context c, Film f, int height, String name) { super("maker"); this.c = c; film = f.copy(); h = height; w = h * 16 / 9; this.name = name; }

    @Override public void run() {
        ContentResolver cr = c.getContentResolver();
        Uri dst = null;
        MediaCodec v = null, a = null;
        Surface in = null;
        Painter paint = null;
        Mixer mixer = null;
        try {
            ContentValues q = new ContentValues();
            q.put(MediaStore.MediaColumns.DISPLAY_NAME, name + ".mp4");
            q.put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4");
            q.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/" + FOLDER);
            q.put(MediaStore.MediaColumns.IS_PENDING, 1);
            dst = cr.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), q);
            if (dst == null) throw new IOException("تعذّر إنشاء الملف");
            try (ParcelFileDescriptor fd = cr.openFileDescriptor(dst, "rw")) {
                mux = new MediaMuxer(fd.getFileDescriptor(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
                MediaFormat f = MediaFormat.createVideoFormat("video/avc", w, h);
                f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
                f.setInteger(MediaFormat.KEY_BIT_RATE, Math.max(1000000, (int) (film.bitrate() * Math.min(1.0, (double) w * h / (film.uhd ? 3840 * 2160 : 1920 * 1080)))));
                f.setInteger(MediaFormat.KEY_FRAME_RATE, FPS);
                f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2);
                f.setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709);
                f.setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED);
                f.setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO);
                try {
                    v = MediaCodec.createEncoderByType("video/avc");
                    v.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                } catch (Exception e) { // some phones make 4K only as HEVC
                    if (v != null) v.release();
                    f.setString(MediaFormat.KEY_MIME, "video/hevc");
                    v = MediaCodec.createEncoderByType("video/hevc");
                    v.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                }
                in = v.createInputSurface();
                v.start();
                boolean sound = !film.sounds.isEmpty();
                tracks = sound ? 2 : 1;
                short[] pcm = new short[2048];
                long sent = 0;
                if (sound) {
                    MediaFormat g = MediaFormat.createAudioFormat("audio/mp4a-latm", Mixer.RATE, 2);
                    g.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
                    g.setInteger(MediaFormat.KEY_BIT_RATE, 192000);
                    a = MediaCodec.createEncoderByType("audio/mp4a-latm");
                    a.configure(g, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                    a.start();
                    mixer = new Mixer(c, film.sounds, film.length());
                }
                paint = new Painter(c, film, in, w, h, true);
                long frames = Math.round(film.length() * FPS), t0 = SystemClock.elapsedRealtime();
                for (long i = 0; i < frames; i++) {
                    if (cancel) throw new InterruptedException();
                    paint.draw(i / (double) FPS, i * 1000000000L / FPS);
                    drain(v, 0, false);
                    while (sound && mixer.left() > 0 && sent < (i + 15) * Mixer.RATE / FPS) { // sound runs slightly ahead
                        int k = a.dequeueInputBuffer(10000);
                        if (k >= 0) {
                            int n = (int) Math.min(mixer.left(), pcm.length / 2);
                            mixer.read(pcm, n);
                            ByteBuffer b = a.getInputBuffer(k);
                            b.clear();
                            b.order(ByteOrder.nativeOrder()).asShortBuffer().put(pcm, 0, n * 2);
                            a.queueInputBuffer(k, 0, n * 4, sent * 1000000 / Mixer.RATE, 0);
                            sent += n;
                        }
                        drain(a, 1, false);
                    }
                    done = (i + 1) / (double) frames;
                    if (i > 60) leftSeconds = (long) ((SystemClock.elapsedRealtime() - t0) / 1000.0 * (1 - done) / done);
                }
                v.signalEndOfInputStream();
                if (sound) {
                    int k;
                    while ((k = a.dequeueInputBuffer(10000)) < 0) drain(a, 1, false);
                    a.queueInputBuffer(k, 0, 0, sent * 1000000 / Mixer.RATE, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                    drain(a, 1, true);
                }
                drain(v, 0, true);
                mux.stop();
                broken = paint.broken.get();
                if (MainActivity.debug) Log.i("Film", "MADE " + frames + " frames in " + (SystemClock.elapsedRealtime() - t0) + "ms broken=" + broken);
            }
            q.clear();
            q.put(MediaStore.MediaColumns.IS_PENDING, 0);
            cr.update(dst, q, null, null);
            result = dst;
        } catch (Exception | OutOfMemoryError e) {
            if (MainActivity.debug) Log.e("Film", "FAILED", e);
            if (dst != null) cr.delete(dst, null, null);
            String m = String.valueOf(e.getMessage());
            error = cancel ? "أُلغي" : m.contains("ENOSPC") || m.contains("No space") ? "لا توجد مساحة كافية في الجوال" : "تعذّر صنع الفيلم: " + m;
        } finally {
            if (paint != null) paint.close();
            if (mixer != null) mixer.close();
            for (MediaCodec x : new MediaCodec[]{v, a}) if (x != null) { try { x.stop(); } catch (RuntimeException ignored) { } x.release(); }
            if (in != null) in.release();
            if (mux != null) try { mux.release(); } catch (RuntimeException ignored) { }
            finished = true;
        }
    }
    private void drain(MediaCodec x, int t, boolean toEnd) throws IOException {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        long t0 = SystemClock.elapsedRealtime();
        while (true) {
            int i = x.dequeueOutputBuffer(info, toEnd ? 10000 : 0);
            if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                track[t] = mux.addTrack(x.getOutputFormat());
                if (--tracks == 0) {
                    mux.start();
                    started = true;
                    for (Piece p : early) mux.writeSampleData(track[p.t], p.b, p.i);
                    early.clear();
                }
                continue;
            }
            if (i < 0) {
                if (!toEnd) return;
                if (SystemClock.elapsedRealtime() - t0 > 30000) throw new IOException("توقف الترميز");
                continue;
            }
            if (info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                ByteBuffer b = x.getOutputBuffer(i);
                b.position(info.offset).limit(info.offset + info.size);
                if (started) mux.writeSampleData(track[t], b, info);
                else {
                    Piece p = new Piece();
                    p.t = t;
                    p.b = ByteBuffer.allocateDirect(info.size);
                    p.b.put(b).flip();
                    p.i = new MediaCodec.BufferInfo();
                    p.i.set(0, info.size, info.presentationTimeUs, info.flags);
                    early.add(p);
                }
            }
            x.releaseOutputBuffer(i, false);
            if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return;
        }
    }
}
