package com.ghaida.voice;

import android.content.*;
import android.media.*;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import java.io.IOException;
import java.nio.*;
import java.util.Arrays;

/** Writes the changed sound to a new M4A file in the Music folder. The original is never touched. */
final class Saver extends Thread {
    static final String FOLDER = "مسرّع الصوت";
    private static final int[] RATES = {8000, 11025, 12000, 16000, 22050, 24000, 32000, 44100, 48000};
    private final Context c;
    private final Uri src;
    private final Dsp.Params p;
    private final String name;
    volatile int percent;
    volatile boolean cancel, finished;
    volatile String error;
    volatile Uri result;
    private MediaCodec enc;
    private MediaMuxer mux;
    private int track = -1, ch, rate;
    private long sent;
    private final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();

    Saver(Context c, Uri src, Dsp.Params p, String name) { super("saver"); this.c = c; this.src = src; this.p = p.copy(); this.name = name; }

    @Override public void run() {
        ContentResolver cr = c.getContentResolver();
        Uri dst = null;
        try (Reader r = new Reader(c, src)) {
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, name + ".m4a");
            v.put(MediaStore.MediaColumns.MIME_TYPE, "audio/mp4");
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/" + FOLDER);
            v.put(MediaStore.MediaColumns.IS_PENDING, 1);
            dst = cr.insert(MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), v);
            if (dst == null) throw new IOException("تعذّر إنشاء الملف");
            try (ParcelFileDescriptor fd = cr.openFileDescriptor(dst, "rw")) {
                mux = new MediaMuxer(fd.getFileDescriptor(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
                Dsp d = null;
                int inRate = 0, inCh = 0;
                Dsp.Out out = this::encode;
                for (int n; (n = r.read()) >= 0; ) {
                    if (cancel) throw new InterruptedException();
                    if (n == 0) continue;
                    if (d == null) {
                        inRate = r.rate; inCh = r.ch;
                        ch = r.ch;
                        rate = Arrays.binarySearch(RATES, r.rate) >= 0 ? r.rate : 48000;
                        MediaFormat f = MediaFormat.createAudioFormat("audio/mp4a-latm", rate, ch);
                        f.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
                        f.setInteger(MediaFormat.KEY_BIT_RATE, Math.min(rate >= 32000 ? 96000 : 48000, rate * 4) * ch);
                        enc = MediaCodec.createEncoderByType("audio/mp4a-latm");
                        enc.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                        enc.start();
                        d = new Dsp(p, r.rate, ch, rate);
                    } else if (inRate != r.rate || inCh != r.ch) throw new IOException("نوع الصوت يتغير داخل الملف");
                    d.process(r.data, n, out);
                    if (r.durationUs > 0) percent = (int) Math.min(99, r.atUs * 100 / r.durationUs);
                }
                if (d == null) throw new IOException("الملف فارغ");
                d.finish(out);
                int i;
                while ((i = enc.dequeueInputBuffer(10000)) < 0) drain(false);
                enc.queueInputBuffer(i, 0, 0, sent * 1000000 / rate, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                drain(true);
                mux.stop();
            }
            v.clear();
            v.put(MediaStore.MediaColumns.IS_PENDING, 0);
            cr.update(dst, v, null, null);
            percent = 100;
            result = dst;
        } catch (Exception e) {
            if (dst != null) cr.delete(dst, null, null);
            String m = String.valueOf(e.getMessage());
            error = cancel ? "أُلغي الحفظ" : m.contains("ENOSPC") || m.contains("No space") ? "لا توجد مساحة كافية" : "تعذّر الحفظ: " + m;
        } finally {
            if (enc != null) { try { enc.stop(); } catch (RuntimeException ignored) { } enc.release(); }
            if (mux != null) try { mux.release(); } catch (RuntimeException ignored) { }
            finished = true;
        }
    }
    private void encode(short[] s, int frames) throws Exception {
        int at = 0;
        while (at < frames) {
            if (cancel) throw new InterruptedException();
            int i = enc.dequeueInputBuffer(10000);
            if (i >= 0) {
                ByteBuffer b = enc.getInputBuffer(i);
                b.clear();
                int n = Math.min(frames - at, b.remaining() / 2 / ch);
                b.order(ByteOrder.nativeOrder()).asShortBuffer().put(s, at * ch, n * ch);
                enc.queueInputBuffer(i, 0, n * ch * 2, sent * 1000000 / rate, 0);
                at += n;
                sent += n;
            }
            drain(false);
        }
    }
    private void drain(boolean toEnd) throws IOException {
        for (long t = SystemClock.elapsedRealtime(); ; ) {
            int i = enc.dequeueOutputBuffer(info, toEnd ? 10000 : 0);
            if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { track = mux.addTrack(enc.getOutputFormat()); mux.start(); continue; }
            if (i < 0) { if (!toEnd) return; if (SystemClock.elapsedRealtime() - t > 15000) throw new IOException("توقف الترميز"); continue; }
            if (info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) mux.writeSampleData(track, enc.getOutputBuffer(i), info);
            enc.releaseOutputBuffer(i, false);
            if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return;
        }
    }
}
