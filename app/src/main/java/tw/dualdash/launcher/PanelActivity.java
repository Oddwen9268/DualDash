package tw.dualdash.launcher;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.GridView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.List;

/** 選 App 與桌面設定。 */
public class PanelActivity extends Activity {
    private static final String[] MODES = {"雙視窗（建議）", "系統分割畫面（實驗）", "單一全螢幕", "內嵌視窗（需要 Shizuku）"};
    private static final String[] SCALES = {"100%", "85%（顯示較多內容）", "70%（顯示最多內容）"};
    /** 開機亮度的選項；-1 為不調整。設定值是這裡的位置，0 為預設 */
    static final int[] BOOT_BRIGHT = {100, 80, 60, 40, -1};
    private Ui ui;
    private Store store;
    private String key;

    static Intent writeSettings(Context c) {
        return new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + c.getPackageName()))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        ui = new Ui(this);
        store = new Store(this);
        key = getIntent().getStringExtra("key");
        if (key == null) finish();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (key == null) return;
        if (key.equals("settings")) settings();
        else if (key.equals("sound")) sound();
        else picker();
    }

    private LinearLayout page(String title) {
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setFitsSystemWindows(true);
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(ui.px(32), ui.px(20), ui.px(32), ui.px(20));
        TextView t = ui.text(title, 30, Ui.TEXT);
        t.setGravity(Gravity.START);
        head.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        TextView close = ui.text(key.equals("open") ? "返回雙屏" : "關閉", 24, Ui.TEXT);
        close.setBackground(ui.tap(Ui.ACTIVE, 16));
        close.setOnClickListener(x -> back());
        head.addView(close, ui.lp(150, 60));
        v.addView(head, ui.lp(-1, -2));
        setContentView(v);
        return v;
    }

    /** 關閉選單就會看到桌面；左右兩屏一直在後面，桌面只會調整有改變的部分 */
    private void back() {
        finish();
    }

    // ---------- 選 App ----------

    private String pickTitle() {
        switch (key) {
            case "pane0": return "新增左屏 App";
            case "pane1": return "新增右屏 App";
            case "home0": return "左屏預設 App";
            case "home1": return "右屏預設 App";
            case "eq": return "選擇音效調整 App";
            case "open": return "所有 App";
            default: return "新增到功能列";
        }
    }

    private void picker() {
        List<Apps.Entry> apps = Apps.list(this, Intent.CATEGORY_LAUNCHER);
        LinearLayout v = page(pickTitle());
        if (key.equals("dock")) {
            List<String> used = store.list("dock");
            apps.removeIf(e -> used.contains(e.id)); // 已在功能列上的不重複列出
        }
        GridView g = new GridView(this);
        g.setNumColumns(7);
        g.setVerticalSpacing(ui.px(12));
        g.setPadding(ui.px(24), 0, ui.px(24), ui.px(24));
        g.setClipToPadding(false);
        g.setAdapter(new BaseAdapter() {
            @Override
            public int getCount() {
                return apps.size();
            }

            @Override
            public Object getItem(int i) {
                return apps.get(i);
            }

            @Override
            public long getItemId(int i) {
                return i;
            }

            @Override
            public View getView(int i, View old, ViewGroup parent) {
                Apps.Entry e = apps.get(i);
                View tile = ui.tile(e.info.loadIcon(getPackageManager()), e.label, 80, 20);
                tile.setPadding(0, ui.px(14), 0, ui.px(14));
                return tile;
            }
        });
        g.setOnItemClickListener((parent, view, i, id) -> {
            String app = apps.get(i).id;
            if (key.equals("open")) {
                store.set("opened", app);
                Apps.start(this, Apps.intent(app), null);
                finish();
            } else if (key.equals("dock")) {
                store.add("dock", app);
                back();
            } else {
                store.assign(key, app);
                back();
            }
        });
        v.addView(g, new LinearLayout.LayoutParams(-1, 0, 1));
    }

    // ---------- 等化器 ----------

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable applyEq = () -> Eq.apply(getApplicationContext());

    private void sound() {
        LinearLayout page = page("等化器");
        boolean on = Eq.on(store);
        LinearLayout top = new LinearLayout(this);
        top.setPadding(ui.px(32), 0, ui.px(32), ui.px(12));
        for (int i = 0; i < Eq.NAMES.length; i++) {
            int index = i;
            boolean chosen = on && i == Eq.preset(store);
            chip(top, Eq.NAMES[i], chosen ? Ui.ACCENT : Ui.BUTTON, chosen ? Ui.PANEL : Ui.TEXT, () -> {
                store.setInt("eqPreset", index);
                turn(true);
            });
        }
        chip(top, on ? "關閉" : "開啟", Ui.ACTIVE, Ui.TEXT, () -> turn(!on));
        page.addView(top, ui.lp(-1, -2));

        EqView curve = new EqView(this, ui, (gains, done) -> {
            Eq.save(store, gains);
            handler.removeCallbacks(applyEq);
            handler.postDelayed(applyEq, done ? 0 : 60);
        });
        curve.show(Eq.gains(store), on);
        LinearLayout.LayoutParams c = new LinearLayout.LayoutParams(-1, 0, 1);
        c.setMargins(ui.px(32), 0, ui.px(32), 0);
        page.addView(curve, c);

        LinearLayout foot = new LinearLayout(this);
        foot.setGravity(Gravity.CENTER_VERTICAL);
        foot.setPadding(ui.px(32), ui.px(12), ui.px(32), ui.px(24));
        TextView say = ui.text(Eq.status + (on ? "。原廠等化器請調成平的，兩邊才不會疊加" : "。選一種風格就會開啟"), 21, Ui.MUTED);
        say.setGravity(Gravity.START);
        foot.addView(say, new LinearLayout.LayoutParams(0, -2, 3));
        chip(foot, "還原這組", Ui.BUTTON, Ui.TEXT, () -> {
            Eq.reset(store);
            Eq.apply(getApplicationContext());
            sound();
        });
        chip(foot, "原廠等化器", Ui.BUTTON, Ui.TEXT, () -> {
            Intent i = Apps.equalizer(this, store.get("eq"));
            if (i != null) open(i);
            else change("eq");
        });
        page.addView(foot, ui.lp(-1, -2));
    }

    private void turn(boolean on) {
        store.setInt("eqOn", on ? 1 : 0);
        Eq.apply(getApplicationContext());
        sound();
    }

    private void chip(LinearLayout into, String name, int color, int textColor, Runnable tap) {
        TextView t = ui.text(name, 24, textColor);
        t.setBackground(ui.tap(color, 16));
        t.setOnClickListener(x -> tap.run());
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, ui.px(68), 1);
        p.leftMargin = ui.px(5);
        p.rightMargin = ui.px(5);
        into.addView(t, p);
    }

    // ---------- 設定 ----------

    private void settings() {
        LinearLayout page = page("桌面設定");
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setPadding(ui.px(32), 0, ui.px(32), ui.px(32));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(v);
        page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        int mode = store.getInt("mode");
        row(v, "顯示模式", MODES[mode], () -> {
            store.setInt("mode", (mode + 1) % MODES.length);
            settings();
        });
        if (mode == Store.MODE_EMBED) {
            row(v, "Shizuku", Embed.status, () -> {
                Intent i = getPackageManager().getLaunchIntentForPackage(Embed.SHIZUKU);
                if (i != null) open(i);
            });
            int scale = store.getInt("scale") % SCALES.length;
            row(v, "內嵌畫面縮放", SCALES[scale], () -> {
                store.setInt("scale", (scale + 1) % SCALES.length);
                settings();
            });
        }
        row(v, "左屏預設 App", name("home0"), () -> change("home0"));
        row(v, "右屏預設 App", name("home1"), () -> change("home1"));
        boolean keep = store.getInt("keepOld") == 1;
        row(v, "換 App 後關閉舊的", keep ? "關" : "開（較順暢）", () -> {
            store.setInt("keepOld", keep ? 0 : 1);
            settings();
        });
        int boot = store.getInt("bootBright") % BOOT_BRIGHT.length;
        row(v, "開機時的亮度", BOOT_BRIGHT[boot] < 0 ? "不調整" : BOOT_BRIGHT[boot] + "%", () -> {
            store.setInt("bootBright", (boot + 1) % BOOT_BRIGHT.length);
            settings();
        });
        row(v, "預設桌面（換回原廠也在這裡）", Apps.isDefaultHome(this) ? "目前是雙屏桌面" : "尚未設為雙屏桌面",
                () -> {
                    Intent home = new Intent(Settings.ACTION_HOME_SETTINGS);
                    boolean has = getPackageManager().resolveActivity(home, 0) != null;
                    open(has ? home : new Intent(Settings.ACTION_SETTINGS)); // 沒有專屬頁時，至少能進系統設定
                });
        if (mode == Store.MODE_WINDOW) { // 只有「雙視窗」模式用得到
            row(v, "自由視窗", Apps.windowsReady(this) ? "已啟用" : "未啟用，點此開啟開發人員選項",
                    () -> open(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)));
            row(v, "固定視窗邊界", EdgeGuard.allowed(this) ? "已開啟" : "未允許，點此開啟", () -> open(EdgeGuard.permission(this)));
        }
        if (!Settings.System.canWrite(this)) row(v, "亮度權限", "未允許，點此開啟", () -> open(writeSettings(this)));

        DisplayMetrics m = new DisplayMetrics();
        getWindowManager().getDefaultDisplay().getRealMetrics(m);
        TextView info = ui.text("雙屏桌面 v" + version() + "\n解析度 " + m.widthPixels + " × " + m.heightPixels + "，" + m.densityDpi + " dpi"
                + "\nAndroid " + Build.VERSION.RELEASE + "，型號 " + Build.MODEL
                + "\n韌體 " + Build.DISPLAY
                + "\n方易通音量 " + (SyuSound.reported < 0 ? "未連線，使用 Android 音量" : SyuSound.reported + " / " + SyuSound.MAX)
                + "\n方易通亮度 " + (SyuSound.reportedBright < 0 ? "未回報" : SyuSound.reportedBright + " / 100")
                + "\n內建音效 " + (Apps.equalizer(this, null) == null ? "找不到" : "找到")
                + "\n等化器 " + Eq.status
                + "\n\n最近的視窗動作\n" + Windows.log(), 22, Ui.MUTED);
        info.setGravity(Gravity.START);
        info.setPadding(0, ui.px(20), 0, 0);
        v.addView(info);
    }

    private String version() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "?";
        }
    }

    private String name(String k) {
        String n = Apps.label(this, store.get(k));
        return n == null ? "未指定" : n;
    }

    private void change(String k) {
        key = k;
        picker();
    }

    private void open(Intent i) {
        try {
            startActivity(i);
        } catch (Exception e) {
            Toast.makeText(this, "這台車機沒有這個設定頁", Toast.LENGTH_LONG).show();
        }
    }

    private void row(LinearLayout into, String title, String value, Runnable tap) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(ui.px(24), 0, ui.px(24), 0);
        r.setBackground(ui.tap(Ui.PANEL, 16));
        TextView a = ui.text(title, 24, Ui.TEXT);
        a.setGravity(Gravity.START);
        r.addView(a, new LinearLayout.LayoutParams(0, -2, 1));
        r.addView(ui.text(value, 22, Ui.ACCENT));
        r.setOnClickListener(x -> tap.run());
        LinearLayout.LayoutParams p = ui.lp(-1, 76);
        p.bottomMargin = ui.px(10);
        into.addView(r, p);
    }
}
