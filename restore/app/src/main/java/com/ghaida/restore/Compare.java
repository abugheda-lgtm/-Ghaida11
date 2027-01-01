package com.ghaida.restore;

import android.content.Context;
import android.graphics.*;
import android.view.*;

/** Before and after in one picture: drag the line, pinch or double-tap to look closer. */
final class Compare extends View {
    private Bitmap before, after;
    private float cut = 0.5f, zoom = 1, ox, oy;
    private boolean line;
    private final Paint p = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG), t = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private final ScaleGestureDetector pinch;
    private final GestureDetector tap;
    private final float d;

    Compare(Context c) {
        super(c);
        d = getResources().getDisplayMetrics().density;
        setBackgroundColor(Color.rgb(18, 24, 27));
        pinch = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector g) { look(zoom * g.getScaleFactor(), g.getFocusX(), g.getFocusY()); return true; }
        });
        tap = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { return true; }
            @Override public boolean onDoubleTap(MotionEvent e) { look(zoom > 1.5f ? 1 : 4, e.getX(), e.getY()); return true; }
            @Override public boolean onScroll(MotionEvent a, MotionEvent b, float x, float y) { if (!line && zoom > 1) { ox -= x; oy -= y; hold(); } return true; }
        });
    }
    void show(Bitmap before, Bitmap after) { this.before = before; this.after = after; zoom = 1; ox = oy = 0; cut = 0.5f; invalidate(); }
    private void look(float z, float x, float y) {
        z = Math.max(1, Math.min(12, z));
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        ox = (ox - (x - cx)) * z / zoom + (x - cx);
        oy = (oy - (y - cy)) * z / zoom + (y - cy);
        zoom = z;
        hold();
    }
    private void hold() {
        fit();
        float mx = Math.max(0, (box.width() - getWidth()) / 2), my = Math.max(0, (box.height() - getHeight()) / 2);
        ox = Math.max(-mx, Math.min(mx, ox));
        oy = Math.max(-my, Math.min(my, oy));
        invalidate();
    }
    private void fit() {
        Bitmap b = after != null ? after : before;
        float k = Math.min(getWidth() / (float) b.getWidth(), getHeight() / (float) b.getHeight()) * zoom, w = b.getWidth() * k / 2, h = b.getHeight() * k / 2, x = getWidth() / 2f + ox, y = getHeight() / 2f + oy;
        box.set(x - w, y - h, x + w, y + h);
    }
    @Override public boolean onTouchEvent(MotionEvent e) {
        if (before == null && after == null) return false;
        float x = getWidth() * cut;
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) { line = after != null && before != null && Math.abs(e.getX() - x) < 36 * d; getParent().requestDisallowInterceptTouchEvent(true); }
        if (line && e.getPointerCount() == 1) { cut = Math.max(0.02f, Math.min(0.98f, e.getX() / getWidth())); invalidate(); }
        else { pinch.onTouchEvent(e); tap.onTouchEvent(e); }
        return true;
    }
    @Override protected void onDraw(Canvas c) {
        if (before == null && after == null) return;
        fit();
        if (after == null || before == null) { c.drawBitmap(after == null ? before : after, null, box, p); return; }
        float x = getWidth() * cut;
        c.save(); c.clipRect(x, 0, getWidth(), getHeight()); c.drawBitmap(before, null, box, p); c.restore();
        c.save(); c.clipRect(0, 0, x, getHeight()); c.drawBitmap(after, null, box, p); c.restore();
        t.setColor(Color.WHITE);
        c.drawRect(x - d, 0, x + d, getHeight(), t);
        c.drawCircle(x, getHeight() / 2f, 14 * d, t);
        label(c, "قبل", getWidth() - 34 * d);
        label(c, "بعد", 34 * d);
    }
    private void label(Canvas c, String s, float x) {
        t.setColor(0xa0000000);
        c.drawRoundRect(x - 24 * d, 10 * d, x + 24 * d, 36 * d, 8 * d, 8 * d, t);
        t.setColor(Color.WHITE);
        t.setTextSize(14 * d);
        t.setTextAlign(Paint.Align.CENTER);
        c.drawText(s, x, 28 * d, t);
    }
}
