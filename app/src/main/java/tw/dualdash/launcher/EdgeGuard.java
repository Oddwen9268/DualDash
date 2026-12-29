package tw.dualdash.launcher;

import android.content.Context;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import java.util.ArrayList;
import java.util.List;

/**
 * 透明擋板。自由視窗外圍約 30dp 的觸控會被當成拖拉邊框；在那一圈蓋上自己的透明視窗，
 * 手指就碰不到邊框。擋板只蓋在 App 外面，不影響 App 裡的操作。
 */
final class EdgeGuard {
    private final Context c;
    private final WindowManager wm;
    private final List<View> strips = new ArrayList<>();
    private List<Rect> shown = new ArrayList<>();

    EdgeGuard(Context c) {
        this.c = c;
        wm = (WindowManager) c.getSystemService(Context.WINDOW_SERVICE);
    }

    static boolean allowed(Context c) {
        return Settings.canDrawOverlays(c);
    }

    static Intent permission(Context c) {
        return new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + c.getPackageName()))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    /** 左右兩屏四周與中間的縫隙；width 為螢幕寬、g 為要擋住的寬度 */
    static List<Rect> around(Rect l, Rect r, int width, int g) {
        List<Rect> out = new ArrayList<>();
        out.add(new Rect(0, l.top - g, width, l.top));
        out.add(new Rect(0, l.bottom, width, l.bottom + g));
        out.add(new Rect(0, l.top, l.left, l.bottom));
        out.add(new Rect(l.right, l.top, r.left, l.bottom));
        out.add(new Rect(r.right, l.top, width, l.bottom));
        return out;
    }

    void show(List<Rect> areas) {
        if (!allowed(c)) return;
        if (!strips.isEmpty() && areas.equals(shown)) return;
        hide();
        for (Rect a : areas) {
            if (a.isEmpty()) continue;
            WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                    a.width(), a.height(), a.left, a.top,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            p.gravity = Gravity.TOP | Gravity.LEFT;
            if (Build.VERSION.SDK_INT >= 30) p.setFitInsetsTypes(0); // 座標以整個螢幕為準
            View v = new View(c);
            v.setOnTouchListener((x, e) -> true);
            try {
                wm.addView(v, p);
                strips.add(v);
            } catch (RuntimeException e) {
                hide(); // 權限剛被收回
                return;
            }
        }
        shown = areas;
    }

    void hide() {
        for (View v : strips) wm.removeView(v);
        strips.clear();
    }
}
