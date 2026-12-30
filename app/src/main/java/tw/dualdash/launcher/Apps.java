package tw.dualdash.launcher;

import android.app.ActivityOptions;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Display;
import android.widget.Toast;
import java.text.Collator;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 查詢與啟動 App。 */
final class Apps {
    private static final int FULLSCREEN = 1, FREEFORM = 5;

    static final class Entry {
        final String id, label;
        final ResolveInfo info;

        Entry(String id, String label, ResolveInfo info) {
            this.id = id;
            this.label = label;
            this.info = info;
        }
    }

    private Apps() {}

    static List<Entry> list(Context c, String category) {
        PackageManager pm = c.getPackageManager();
        List<Entry> out = new ArrayList<>();
        Intent q = new Intent(Intent.ACTION_MAIN).addCategory(category);
        for (ResolveInfo r : pm.queryIntentActivities(q, 0)) {
            if (r.activityInfo.packageName.equals(c.getPackageName())) continue;
            String id = new ComponentName(r.activityInfo.packageName, r.activityInfo.name).flattenToString();
            out.add(new Entry(id, String.valueOf(r.loadLabel(pm)), r));
        }
        Collator order = Collator.getInstance(Locale.TRADITIONAL_CHINESE);
        out.sort((a, b) -> order.compare(a.label, b.label));
        return out;
    }

    /** 先比對套件名，再比對完全相同的名稱，最後才比對部分名稱。 */
    static String find(List<Entry> apps, String pkg, String... names) {
        if (pkg != null) for (Entry e : apps) if (e.id.startsWith(pkg + "/")) return e.id;
        for (String n : names) for (Entry e : apps) if (e.label.equalsIgnoreCase(n)) return e.id;
        for (String n : names)
            for (Entry e : apps)
                if (e.label.toLowerCase(Locale.ROOT).contains(n.toLowerCase(Locale.ROOT))) return e.id;
        return null;
    }

    static String label(Context c, String id) {
        try {
            PackageManager pm = c.getPackageManager();
            return String.valueOf(pm.getActivityInfo(ComponentName.unflattenFromString(id), 0).loadLabel(pm));
        } catch (Exception e) {
            return null; // 未指定或已解除安裝
        }
    }

    static Drawable icon(Context c, String id) {
        try {
            return c.getPackageManager().getActivityIcon(ComponentName.unflattenFromString(id));
        } catch (Exception e) {
            return null;
        }
    }

    static Intent intent(String id) {
        return new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setComponent(ComponentName.unflattenFromString(id))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
    }

    /** bounds 為 null 時全螢幕開啟，否則以該範圍的自由視窗開啟。 */
    static Bundle options(Context c, Rect bounds) {
        return options(c, bounds, bounds == null);
    }

    static Bundle options(Context c, Rect bounds, boolean full) {
        return options(c, bounds, full, Display.DEFAULT_DISPLAY);
    }

    private static Bundle options(Context c, Rect bounds, boolean full, int display) {
        ActivityOptions o = ActivityOptions.makeCustomAnimation(c, 0, 0); // 不播動畫，切換較快
        o.setLaunchDisplayId(display);
        if (bounds != null) o.setLaunchBounds(bounds);
        Bundle b = o.toBundle();
        if (b == null) b = new Bundle();
        // 公開 API 沒有指定視窗模式的方法，直接帶入系統使用的鍵值
        b.putInt("android.activity.windowingMode", full ? FULLSCREEN : FREEFORM);
        return b;
    }

    static boolean start(Context c, Intent i, Rect bounds) {
        return start(c, i, options(c, bounds));
    }

    /** 在指定的虛擬螢幕上全螢幕開啟 */
    static boolean startOn(Context c, Intent i, int display) {
        return start(c, i, options(c, null, true, display));
    }

    private static boolean start(Context c, Intent i, Bundle options) {
        try {
            c.startActivity(i, options);
            return true;
        } catch (Exception e) {
            Toast.makeText(c, "無法開啟：" + e.getMessage(), Toast.LENGTH_LONG).show();
            return false;
        }
    }

    static boolean windowsReady(Context c) {
        if (c.getPackageManager().hasSystemFeature(PackageManager.FEATURE_FREEFORM_WINDOW_MANAGEMENT)) return true;
        try {
            return Settings.Global.getInt(c.getContentResolver(), "enable_freeform_support", 0) == 1;
        } catch (Exception e) {
            return false;
        }
    }

    static boolean isDefaultHome(Context c) {
        ResolveInfo r = c.getPackageManager().resolveActivity(
                new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
                PackageManager.MATCH_DEFAULT_ONLY);
        return r != null && r.activityInfo.packageName.equals(c.getPackageName());
    }

    /** 原廠車機設定；沒有時改開 Android 設定 */
    static Intent carSettings(Context c) {
        Intent i = c.getPackageManager().getLaunchIntentForPackage("com.syu.settings");
        if (i == null) {
            ComponentName syu = new ComponentName("com.syu.settings", "com.syu.settings.MainActivity");
            i = label(c, syu.flattenToString()) == null ? new Intent(Settings.ACTION_SETTINGS)
                    : new Intent(Intent.ACTION_MAIN).setComponent(syu);
        }
        return i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    /** 方易通內建音效；使用者自行指定的優先。 */
    static Intent equalizer(Context c, String chosen) {
        if (label(c, chosen) != null) return intent(chosen);
        Intent i = c.getPackageManager().getLaunchIntentForPackage("com.syu.eq");
        if (i == null) {
            ComponentName syu = new ComponentName("com.syu.eq", "com.syu.eq.Launch");
            if (label(c, syu.flattenToString()) == null) return null;
            i = new Intent(Intent.ACTION_MAIN).setComponent(syu);
        }
        return i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }
}
