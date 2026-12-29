package tw.dualdash.launcher;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** 共用外觀。尺寸以 1500×900 設計稿為準，依實際解析度等比例縮放。 */
final class Ui {
    static final int PANEL = Color.parseColor("#161B20");
    static final int BUTTON = Color.parseColor("#1B2127");
    static final int ACTIVE = Color.parseColor("#35404A");
    static final int TEXT = Color.parseColor("#EEF1F3");
    static final int MUTED = Color.parseColor("#A9B4BC");
    static final int DANGER = Color.parseColor("#B3372A");
    static final int ACCENT = Color.parseColor("#F2A541");

    final Context c;
    private final float k;

    Ui(Context c) {
        this.c = c;
        DisplayMetrics m = new DisplayMetrics();
        ((WindowManager) c.getSystemService(Context.WINDOW_SERVICE)).getDefaultDisplay().getRealMetrics(m);
        k = Math.min(m.heightPixels / 900f, m.widthPixels / 1500f);
    }

    int px(float design) {
        return Math.round(design * k);
    }

    Drawable box(int color, float radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(px(radius));
        return g;
    }

    Drawable tap(int color, float radius) {
        return new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), box(color, radius), box(Color.WHITE, radius));
    }

    TextView text(String s, float size, int color) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextColor(color);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(size));
        t.setGravity(Gravity.CENTER);
        return t;
    }

    ImageView iconButton(int res, String description, int w, int h) {
        ImageView v = new ImageView(c);
        v.setImageResource(res);
        v.setContentDescription(description);
        v.setBackground(tap(BUTTON, 14));
        int side = px((w - 28) / 2f), top = px((h - 28) / 2f);
        v.setPadding(side, top, side, top);
        return v;
    }

    LinearLayout.LayoutParams lp(float w, float h) {
        return new LinearLayout.LayoutParams(w > 0 ? px(w) : (int) w, h > 0 ? px(h) : (int) h);
    }

    /** 圖示在上、名稱在下的按鈕 */
    LinearLayout tile(Drawable icon, String label, float iconSize, float textSize) {
        LinearLayout v = new LinearLayout(c);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setGravity(Gravity.CENTER);
        ImageView i = new ImageView(c);
        i.setImageDrawable(icon);
        v.addView(i, lp(iconSize, iconSize));
        TextView t = text(label, textSize, TEXT);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setPadding(px(4), px(6), px(4), 0);
        v.addView(t, lp(-2, -2));
        v.setContentDescription(label);
        return v;
    }
}
