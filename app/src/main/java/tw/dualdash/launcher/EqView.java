package tw.dualdash.launcher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.MotionEvent;
import android.view.View;

/** 十段等化曲線；在任一直行上下拖動即可調整。 */
final class EqView extends View {
    interface Changed {
        void to(float[] gains, boolean done);
    }

    private final Ui ui;
    private final Changed changed;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float[] gains;
    private boolean active;
    private int held = -1;

    EqView(Context c, Ui ui, Changed changed) {
        super(c);
        this.ui = ui;
        this.changed = changed;
        setContentDescription("等化器曲線");
    }

    void show(float[] gains, boolean active) {
        this.gains = gains;
        this.active = active;
        invalidate();
    }

    private float x(int i) {
        return getWidth() * (i + 0.5f) / Eq.FREQ.length;
    }

    private float top() {
        return ui.px(64);
    }

    private float bottom() {
        return getHeight() - ui.px(64);
    }

    private float y(float db) {
        return top() + (bottom() - top()) * (Eq.MAX_DB - db) / (2f * Eq.MAX_DB);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (gains == null) return;
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Ui.ACTIVE);
        paint.setStrokeWidth(ui.px(2));
        canvas.drawLine(x(0), y(0), x(gains.length - 1), y(0), paint);
        for (int i = 0; i < gains.length; i++) {
            paint.setColor(Ui.ACTIVE);
            paint.setStrokeWidth(ui.px(8));
            canvas.drawLine(x(i), top(), x(i), bottom(), paint);
            paint.setTextSize(ui.px(24));
            paint.setColor(i == held ? Ui.ACCENT : Ui.TEXT);
            canvas.drawText((gains[i] > 0 ? "+" : "") + gains[i], x(i), ui.px(34), paint);
            paint.setColor(Ui.MUTED);
            int hz = Eq.FREQ[i];
            canvas.drawText(hz >= 1000 ? hz / 1000 + "k" : String.valueOf(hz), x(i), getHeight() - ui.px(12), paint);
        }
        int color = active ? Ui.ACCENT : Ui.MUTED;
        Path line = new Path();
        int steps = 180;
        for (int i = 0; i <= steps; i++) {
            float band = (gains.length - 1) * i / (float) steps;
            float px = getWidth() * (band + 0.5f) / gains.length;
            float py = y(Eq.at(gains, Eq.FREQ[0] * Math.pow(2, band)));
            if (i == 0) line.moveTo(px, py);
            else line.lineTo(px, py);
        }
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(ui.px(4));
        paint.setColor(color);
        canvas.drawPath(line, paint);
        paint.setStyle(Paint.Style.FILL);
        for (int i = 0; i < gains.length; i++) canvas.drawCircle(x(i), y(gains[i]), ui.px(i == held ? 20 : 15), paint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (gains == null) return false;
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            held = Math.max(0, Math.min(gains.length - 1, (int) (e.getX() * gains.length / getWidth())));
        }
        if (held < 0) return false;
        boolean done = action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL;
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE) {
            float db = Eq.MAX_DB - (e.getY() - top()) * 2 * Eq.MAX_DB / (bottom() - top());
            gains[held] = Eq.limit(Math.round(db * 2) / 2f); // 每格 0.5 dB
        }
        if (done) held = -1;
        invalidate();
        changed.to(gains, done);
        return true;
    }
}
