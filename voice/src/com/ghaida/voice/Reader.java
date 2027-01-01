package com.ghaida.voice;

import android.content.Context;
import android.media.*;
import android.net.Uri;
import java.io.IOException;
import java.nio.*;

/** Decodes the sound of an audio or video file to 16-bit samples. */
final class Reader implements AutoCloseable {
    private final MediaExtractor ex = new MediaExtractor();
    private MediaCodec codec;
    private final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
    private boolean fed, done;
    private int srcCh;
    private boolean isFloat;
    int rate, ch;          // known after the first read
    long durationUs, atUs; // position of the last block
    short[] data = new short[0];

    Reader(Context c, Uri u) throws IOException {
        try {
            ex.setDataSource(c, u, null);
            MediaFormat f = null;
            for (int i = 0; i < ex.getTrackCount() && f == null; i++) {
                MediaFormat g = ex.getTrackFormat(i);
                if (g.getString(MediaFormat.KEY_MIME).startsWith("audio/")) { f = g; ex.selectTrack(i); }
            }
            if (f == null) throw new IOException("لا يوجد صوت في هذا الملف");
            durationUs = f.containsKey(MediaFormat.KEY_DURATION) ? f.getLong(MediaFormat.KEY_DURATION) : 0;
            codec = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME));
            codec.configure(f, null, null, 0);
            codec.start();
            format(f);
        } catch (IOException | RuntimeException e) { close(); throw e; }
    }
    private void format(MediaFormat f) {
        rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE);
        srcCh = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
        ch = Math.min(2, srcCh);
        isFloat = f.containsKey(MediaFormat.KEY_PCM_ENCODING) && f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT;
    }
    void seek(long us) {
        ex.seekTo(us, MediaExtractor.SEEK_TO_CLOSEST_SYNC);
        codec.flush();
        fed = done = false;
        atUs = us;
    }
    /** Frames now in data, 0 when nothing is ready yet, -1 at the end. */
    int read() {
        if (done) return -1;
        if (!fed) {
            int i = codec.dequeueInputBuffer(2000);
            if (i >= 0) {
                int n = ex.readSampleData(codec.getInputBuffer(i), 0);
                if (n < 0) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); fed = true; }
                else { codec.queueInputBuffer(i, 0, n, Math.max(0, ex.getSampleTime()), 0); ex.advance(); }
            }
        }
        int i = codec.dequeueOutputBuffer(info, 5000);
        if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { format(codec.getOutputFormat()); return 0; }
        if (i < 0) return 0;
        int frames = 0;
        if (info.size > 0) {
            ByteBuffer b = codec.getOutputBuffer(i);
            b.position(info.offset).limit(info.offset + info.size);
            b.order(ByteOrder.nativeOrder());
            frames = info.size / (isFloat ? 4 : 2) / srcCh;
            if (data.length < frames * ch) data = new short[frames * ch];
            FloatBuffer fb = isFloat ? b.asFloatBuffer() : null;
            ShortBuffer sb = isFloat ? null : b.asShortBuffer();
            for (int k = 0; k < frames; k++) for (int c = 0; c < ch; c++) {
                int at = k * srcCh + c;
                data[k * ch + c] = isFloat ? (short) Math.max(-32768, Math.min(32767, fb.get(at) * 32767)) : sb.get(at);
            }
            atUs = info.presentationTimeUs;
        }
        codec.releaseOutputBuffer(i, false);
        if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) { done = true; if (frames == 0) return -1; }
        return frames;
    }
    @Override public void close() {
        if (codec != null) { try { codec.stop(); } catch (RuntimeException ignored) { } codec.release(); codec = null; }
        ex.release();
    }
}
