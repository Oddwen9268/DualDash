package tw.dualdash.launcher;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.database.ContentObserver;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 桌面本體：上方左右兩屏，下方功能列。 */
public class MainActivity extends Activity {
    private static final float[][] RATIO = {{5, 5}, {6, 4}, {7, 3}, {3, 7}, {4, 6}};

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable openPanes = this::openBoth;
    private final Runnable openRight = () -> openPane(1);
    private final FrameLayout[] slot = new FrameLayout[2];
    /** 各 App 上次被放在哪個範圍 */
    private final Map<String, Rect> placed = new HashMap<>();
    /** 剛被換掉、等著關閉的 App */
    private final Set<String> closing = new HashSet<>();
    private final Runnable closeReplaced = this::closeReplaced;
    private FrameLayout screen;
    private Ui ui;
    private Store store;
    private PaneState panes;
    private AudioManager audio;
    private SyuSound syu;
    private EdgeGuard edge;
    private int guard;
    private boolean started;
    private SeekBar volume, brightness;
    private TextView volumeText, brightnessText;
    private ImageView volumeIcon;
    private int lastVolume = 8;
    /** 長按後等待確認移除的項目（清單|App）；沒有時為 null */
    private String removing;
    private final Runnable cancelRemove = () -> {
        removing = null;
        render();
    };

    private final ContentObserver systemChange = new ContentObserver(handler) {
        @Override
        public void onChange(boolean self) {
            showLevels();
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        ui = new Ui(this);
        store = new Store(this);
        audio = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        syu = new SyuSound(getApplicationContext(), handler, this::showLevels);
        syu.connect();
        edge = new EdgeGuard(getApplicationContext());
        store.firstRun(Apps.list(this, Intent.CATEGORY_LAUNCHER));
        store.fillTabs();
        getContentResolver().registerContentObserver(Settings.System.CONTENT_URI, true, systemChange);
        render();
        reopen(1500); // 開機時稍等系統就緒
    }

    /** 按 Home 鍵，或從選單選完 App 回來 */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handler.removeCallbacks(cancelRemove);
        removing = null;
        render();
        reopen(closing.isEmpty() ? 200 : 450);
    }

    @Override
    protected void onStart() {
        super.onStart();
        started = true;
    }

    /** 桌面被全螢幕 App 完全蓋住時，收起擋板，才不會擋到別的 App */
    @Override
    protected void onStop() {
        started = false;
        edge.hide();
        super.onStop();
    }

    @Override
    protected void onResume() {
        super.onResume();
        showLevels();
    }

    @Override
    protected void onDestroy() {
        syu.close();
        edge.hide();
        handler.removeCallbacksAndMessages(null);
        getContentResolver().unregisterContentObserver(systemChange);
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        // 桌面不因返回鍵關閉
    }

    private int mode() {
        return store.getInt("mode");
    }

    private boolean windows() {
        return mode() == Store.MODE_WINDOW && Apps.windowsReady(this);
    }

    // ---------- 開啟 App ----------

    private void reopen(long delay) {
        handler.removeCallbacks(openPanes);
        handler.removeCallbacks(openRight);
        if (windows()) handler.postDelayed(openPanes, delay);
    }

    private void openBoth() {
        if (mode() == Store.MODE_SPLIT) {
            if (Apps.label(this, panes.now[0]) == null || Apps.label(this, panes.now[1]) == null) return;
            startActivity(new Intent(this, SplitActivity.class)
                    .putExtra("left", panes.now[0]).putExtra("right", panes.now[1])
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            return;
        }
        if (windows() && !EdgeGuard.allowed(this) && store.getInt("askedEdge") == 0) {
            store.setInt("askedEdge", 1); // 只主動問一次，之後可在設定裡開
            Toast.makeText(this, "請允許「顯示在其他應用程式上層」，視窗邊界才不會被拉動，再按 Home 鍵回來", Toast.LENGTH_LONG).show();
            Apps.start(this, EdgeGuard.permission(this), null);
            return;
        }
        closeReplaced();
        openPane(0);
        // 兩個 App 同時啟動時，第二個可能不會出現，所以錯開
        handler.removeCallbacks(openRight);
        handler.postDelayed(openRight, 400);
        if (!closing.isEmpty()) { // 有些 App 停得比較慢，稍後再關一次
            handler.removeCallbacks(closeReplaced);
            handler.postDelayed(closeReplaced, 3000);
        }
    }

    private void openPane(int i) {
        String app = panes.now[i];
        if (Apps.label(this, app) == null) return;
        Rect r = null;
        if (windows()) {
            r = area(slot[i]);
            if (r.isEmpty()) return;
            if (started) edge.show(EdgeGuard.around(area(slot[0]), area(slot[1]), area(screen).right, guard));
        }
        place(app, r, r != null && !r.equals(placed.get(app)));
    }

    private static Rect area(View v) {
        int[] at = new int[2];
        v.getLocationOnScreen(at);
        return new Rect(at[0], at[1], at[0] + v.getWidth(), at[1] + v.getHeight());
    }

    /**
     * 把 App 放到指定範圍。已開著的 App 只會被叫到前面，不會套用新的大小，
     * 所以範圍改變時要讓它重新載入（reload）才會貼齊框架。
     */
    private void place(String app, Rect r, boolean reload) {
        Intent i = Apps.intent(app);
        if (reload) i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK);
        if (Apps.start(this, i, r)) placed.put(app, r);
    }

    /** 把這一屏的 App 放大到整個畫面（保留車機狀態列）；按 Home 鍵回到雙屏 */
    private void openFull(int i) {
        String app = panes.now[i];
        if (Apps.label(this, app) == null) return;
        handler.removeCallbacks(openPanes);
        handler.removeCallbacks(openRight);
        Rect r = null;
        if (windows()) {
            int[] at = new int[2];
            screen.getLocationOnScreen(at);
            r = new Rect(at[0] + screen.getPaddingLeft(), at[1] + screen.getPaddingTop(),
                    at[0] + screen.getWidth() - screen.getPaddingRight(),
                    at[1] + screen.getHeight() - screen.getPaddingBottom());
        }
        edge.hide();
        place(app, r, r != null);
    }

    /** 長按：該格變成「移除」，再點一次才真的移除，避免行車顛簸誤刪 */
    private void askRemove(String list, String app) {
        removing = list + "|" + app;
        render();
        handler.removeCallbacks(cancelRemove);
        handler.postDelayed(cancelRemove, 4000);
    }

    /** 有格子正等待移除時，這次點擊只用來確認或取消 */
    private boolean handledRemove(String list, String app) {
        if (removing == null) return false;
        handler.removeCallbacks(cancelRemove);
        if (removing.equals(list + "|" + app)) store.remove(list, app); // 不會解除安裝
        removing = null;
        render();
        return true;
    }

    /** 點每屏上方的快選：直接在那一屏換 App */
    private void tapTab(int i, String app) {
        if (handledRemove("tabs" + i, app)) return;
        String left = panes.now[0], right = panes.now[1];
        if (app.equals(panes.now[i]) && windows()) { // 點目前的 App：重新貼齊框架
            placed.remove(app);
            openPane(i);
            return;
        }
        panes.put(i, app);
        if (!windows() && mode() != Store.MODE_SPLIT) { // 單一全螢幕，或自由視窗還沒啟用
            store.save(panes);
            render();
            Apps.start(this, Apps.intent(app), null);
            return;
        }
        show(left, right);
    }

    private void tapDock(String app) {
        if (handledRemove("dock", app)) return;
        String left = panes.now[0], right = panes.now[1];
        if (mode() == Store.MODE_WINDOW && !windows()) {
            // 自由視窗還沒啟用：先以全螢幕開啟，不讓按鈕失效
            Apps.start(this, Apps.intent(app), null);
            return;
        }
        if (mode() == Store.MODE_FULL) {
            Apps.start(this, Apps.intent(app), null);
            return;
        }
        panes.tap(app, store.side(app));
        show(left, right);
    }

    /** 儲存並開啟有變動的那一屏；left、right 是變動前的 App */
    private void show(String left, String right) {
        store.save(panes);
        boolean l = changed(left, panes.now[0]), r = changed(right, panes.now[1]);
        if (windows() && store.getInt("keepOld") == 0) {
            closing.clear();
            if (gone(left)) closing.add(left);
            if (gone(right)) closing.add(right);
            if (!closing.isEmpty()) {
                // 被蓋住的自由視窗仍會持續運算。先讓桌面回到最上層，舊 App 才會停下來，
                // 接著 onNewIntent 會關掉它，再重新開啟左右兩屏
                startActivity(StartActivity.home(this));
                return;
            }
        }
        render();
        // 等新版面排好，才量得到視窗範圍
        handler.postDelayed(() -> {
            if (l == r || mode() == Store.MODE_SPLIT) openBoth();
            else openPane(l ? 0 : 1);
        }, 100);
    }

    private boolean gone(String app) {
        return app != null && !app.equals(panes.now[0]) && !app.equals(panes.now[1]);
    }

    /** 只會關掉已停在背景的程序；正在播音樂或導航中的 App 系統不會關 */
    private void closeReplaced() {
        ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
        for (String app : closing) {
            placed.remove(app);
            ComponentName c = ComponentName.unflattenFromString(app);
            if (c != null && gone(app)) am.killBackgroundProcesses(c.getPackageName());
        }
    }

    private static boolean changed(String a, String b) {
        return a == null ? b != null : !a.equals(b);
    }

    private void openEqualizer() {
        Intent i = Apps.equalizer(this, store.get("eq"));
        if (i == null) {
            Toast.makeText(this, "找不到內建音效，請指定一個 App", Toast.LENGTH_LONG).show();
            pick("eq");
        } else {
            Apps.start(this, i, null);
        }
    }

    /** 選單要用獨立畫面：桌面自己的對話框會被上方的 App 視窗蓋住 */
    private void pick(String key) {
        Apps.start(this, new Intent(this, PanelActivity.class).putExtra("key", key)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK), null);
    }

    // ---------- 畫面 ----------

    private void render() {
        panes = store.panes();
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        FrameLayout frame = new FrameLayout(this);
        screen = frame;
        frame.setFitsSystemWindows(true); // 避開車機原廠的狀態列與導覽列
        FrameLayout.LayoutParams fill = new FrameLayout.LayoutParams(-1, -1);
        fill.setMargins(ui.px(12), ui.px(8), ui.px(12), ui.px(12));
        frame.addView(root, fill);

        // 系統在自由視窗外圍 30dp 內會攔截觸控（用來拖拉大小），按鈕都要離開這個範圍
        guard = Math.max(ui.px(12), (int) Math.ceil(getResources().getDisplayMetrics().density * 30) + 4);

        float[] ratio = RATIO[store.getInt("ratio") % RATIO.length];
        LinearLayout bar = new LinearLayout(this);
        bar.addView(tabs(0), new LinearLayout.LayoutParams(0, -1, 1));
        bar.addView(tools(ratio), ui.lp(-2, -1));
        bar.addView(tabs(1), new LinearLayout.LayoutParams(0, -1, 1));
        root.addView(bar, ui.lp(-1, 56));

        LinearLayout top = new LinearLayout(this);
        top.addView(paneView(0), new LinearLayout.LayoutParams(0, -1, ratio[0]));
        top.addView(new View(this), new LinearLayout.LayoutParams(guard, -1)); // 兩個視窗的感應區不重疊
        top.addView(paneView(1), new LinearLayout.LayoutParams(0, -1, ratio[1]));
        LinearLayout.LayoutParams t = new LinearLayout.LayoutParams(-1, 0, 1);
        t.topMargin = guard;
        root.addView(top, t);

        LinearLayout.LayoutParams d = ui.lp(-1, 116);
        d.topMargin = guard;
        root.addView(dock(), d);
        setContentView(frame);
        showLevels();
    }

    private View paneView(int i) {
        String name = Apps.label(this, panes.now[i]);
        FrameLayout body = new FrameLayout(this);
        body.setBackground(ui.tap(Ui.PANEL, 22));
        LinearLayout hint = ui.tile(name == null ? getDrawable(R.drawable.ic_add) : Apps.icon(this, panes.now[i]),
                name == null ? "點一下選擇 App" : "點一下開啟", 96, 24);
        body.addView(hint, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        body.setOnClickListener(x -> {
            if (Apps.label(this, panes.now[i]) == null) pick("pane" + i);
            else if (mode() == Store.MODE_SPLIT) openBoth();
            else openPane(i);
        });
        slot[i] = body;
        return body;
    }

    /** 每屏上方的快選列。放在視窗外面，才不會被 App 蓋住 */
    private View tabs(int i) {
        LinearLayout row = new LinearLayout(this);
        LinearLayout v = new LinearLayout(this);
        String key = "tabs" + i, now = panes.now[i];
        List<String> apps = store.list(key);
        int saved = 0;
        for (String app : apps) if (Apps.label(this, app) != null) saved++;
        if (now != null && !apps.contains(now)) apps.add(0, now); // 從功能列開的 App 也顯示名稱
        for (String app : apps) {
            String name = Apps.label(this, app);
            if (name == null) continue;
            boolean active = app.equals(now), remove = (key + "|" + app).equals(removing);
            LinearLayout b = new LinearLayout(this);
            b.setGravity(Gravity.CENTER);
            b.setPadding(ui.px(10), 0, ui.px(10), 0);
            b.setBackground(ui.tap(remove ? Ui.DANGER : active ? Ui.ACTIVE : Ui.PANEL, 14));
            b.setContentDescription(remove ? "移除 " + name : name);
            ImageView icon = new ImageView(this);
            icon.setImageDrawable(remove ? getDrawable(R.drawable.ic_remove) : Apps.icon(this, app));
            b.addView(icon, ui.lp(38, 38));
            if (active || remove) {
                TextView label = ui.text(remove ? "移除" : name, 21, Ui.TEXT);
                label.setSingleLine(true);
                label.setMaxWidth(ui.px(150));
                label.setEllipsize(TextUtils.TruncateAt.END);
                label.setPadding(ui.px(10), 0, ui.px(4), 0);
                b.addView(label);
            }
            b.setOnClickListener(x -> tapTab(i, app));
            if (store.list(key).contains(app)) {
                b.setOnLongClickListener(x -> {
                    askRemove(key, app);
                    return true;
                });
            }
            LinearLayout.LayoutParams p = ui.lp(-2, 56);
            p.rightMargin = ui.px(6);
            v.addView(b, p);
        }
        if (saved < Store.TABS_MAX) {
            View add = ui.iconButton(R.drawable.ic_add, i == 0 ? "新增左屏 App" : "新增右屏 App", 56, 56);
            add.setOnClickListener(x -> pick("pane" + i));
            v.addView(add, ui.lp(56, 56));
        }
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.addView(v);
        row.addView(scroll, new LinearLayout.LayoutParams(0, -1, 1));
        View full = ui.iconButton(R.drawable.ic_full, i == 0 ? "左屏 App 全螢幕" : "右屏 App 全螢幕", 56, 56);
        full.setOnClickListener(x -> openFull(i));
        LinearLayout.LayoutParams f = ui.lp(56, 56);
        f.leftMargin = ui.px(6);
        row.addView(full, f);
        return row;
    }

    /** 上方中間：左右對調、比例、設定 */
    private View tools(float[] ratio) {
        LinearLayout v = new LinearLayout(this);
        v.setPadding(ui.px(14), 0, ui.px(20), 0);

        View swap = ui.iconButton(R.drawable.ic_swap, "左右對調", 64, 56);
        swap.setOnClickListener(x -> {
            panes.swap();
            store.save(panes);
            render();
            reopen(100);
        });
        TextView size = ui.text((int) ratio[0] + ":" + (int) ratio[1], 22, Ui.TEXT);
        size.setBackground(ui.tap(Ui.BUTTON, 14));
        size.setContentDescription("切換左右比例");
        size.setOnClickListener(x -> {
            store.setInt("ratio", (store.getInt("ratio") + 1) % RATIO.length);
            render();
            reopen(100);
        });
        size.setOnLongClickListener(x -> {
            store.setInt("ratio", 0);
            render();
            reopen(100);
            return true;
        });
        View settings = ui.iconButton(R.drawable.ic_settings, "桌面設定", 64, 56);
        settings.setOnClickListener(x -> pick("settings"));

        for (View b : new View[] {swap, size, settings}) {
            LinearLayout.LayoutParams p = ui.lp(64, 56);
            p.leftMargin = ui.px(6);
            v.addView(b, p);
        }
        return v;
    }

    private View dock() {
        LinearLayout v = new LinearLayout(this);
        v.setGravity(Gravity.CENTER_VERTICAL);
        v.setBackground(ui.box(Ui.PANEL, 22));
        v.setPadding(ui.px(24), 0, ui.px(24), 0);

        dockButton(v, getDrawable(R.drawable.ic_grid), "主畫面", Ui.PANEL, () -> pick("open"), () -> pick("open"));
        int count = 0;
        for (String app : store.list("dock")) {
            String name = Apps.label(this, app);
            if (name == null) continue; // 已解除安裝，或開機時儲存空間還沒就緒
            count++;
            boolean active = app.equals(panes.now[0]) || app.equals(panes.now[1]);
            if (("dock|" + app).equals(removing)) {
                dockButton(v, getDrawable(R.drawable.ic_remove), "移除", Ui.DANGER, () -> tapDock(app), () -> {});
            } else {
                dockButton(v, Apps.icon(this, app), name, active ? Ui.ACTIVE : Ui.PANEL,
                        () -> tapDock(app), () -> askRemove("dock", app));
            }
        }
        if (count < Store.DOCK_MAX) {
            dockButton(v, getDrawable(R.drawable.ic_add), "新增", Ui.PANEL, () -> pick("dock"), () -> pick("dock"));
        }
        dockButton(v, getDrawable(R.drawable.ic_eq), "音效", Ui.PANEL, this::openEqualizer, () -> pick("eq"));

        volumeIcon = ui.iconButton(R.drawable.ic_volume, "靜音", 56, 56);
        volumeIcon.setOnClickListener(x -> {
            if (syu.ready()) {
                syu.toggleMute();
                return;
            }
            int now = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
            if (now > 0) lastVolume = now;
            setVolume(now > 0 ? 0 : lastVolume);
            showLevels();
        });
        LinearLayout.LayoutParams vi = ui.lp(56, 56);
        vi.leftMargin = ui.px(16);
        v.addView(volumeIcon, vi);
        volume = slider(v, "音量", 0, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC), this::setVolume);
        volumeText = ui.text("", 24, Ui.TEXT);
        v.addView(volumeText, ui.lp(44, -2));

        ImageView sun = new ImageView(this);
        sun.setImageResource(R.drawable.ic_sun);
        LinearLayout.LayoutParams s = ui.lp(32, 32);
        s.leftMargin = ui.px(16);
        v.addView(sun, s);
        brightness = slider(v, "亮度", 10, 100, this::setBrightness);
        brightnessText = ui.text("", 24, Ui.TEXT);
        v.addView(brightnessText, ui.lp(68, -2));
        return v;
    }

    private void dockButton(LinearLayout into, Drawable icon, String name, int color, Runnable tap, Runnable hold) {
        LinearLayout b = ui.tile(icon, name, 44, 17);
        b.setBackground(ui.tap(color, 18));
        b.setOnClickListener(x -> tap.run());
        b.setOnLongClickListener(x -> {
            hold.run();
            return true;
        });
        LinearLayout.LayoutParams p = ui.lp(92, 92);
        p.rightMargin = ui.px(8);
        into.addView(b, p);
    }

    interface Level {
        void set(int value);
    }

    private SeekBar slider(LinearLayout into, String name, int min, int max, Level level) {
        SeekBar s = new SeekBar(this);
        s.setMax(max);
        s.setMin(min);
        s.setContentDescription(name);
        s.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                if (fromUser) level.set(value);
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {}

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
                showLevels();
            }
        });
        into.addView(s, new LinearLayout.LayoutParams(0, ui.px(64), 1));
        return s;
    }

    // ---------- 音量與亮度 ----------

    private void setVolume(int value) {
        if (syu.ready()) {
            syu.set(value);
            return;
        }
        try {
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, value, 0);
        } catch (SecurityException e) {
            Toast.makeText(this, "系統不允許調整音量", Toast.LENGTH_SHORT).show();
        }
        volumeText.setText(String.valueOf(value));
    }

    private void setBrightness(int percent) {
        if (!Settings.System.canWrite(this)) {
            if (brightness.isEnabled()) {
                brightness.setEnabled(false); // 避免拖動時重複跳出授權頁
                Toast.makeText(this, "請允許「修改系統設定」，才能調整亮度", Toast.LENGTH_LONG).show();
                Apps.start(this, PanelActivity.writeSettings(this), null);
            }
            return;
        }
        Settings.System.putInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
        Settings.System.putInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS,
                Math.round(percent * 255 / 100f));
        brightnessText.setText(percent + "%");
    }

    private void showLevels() {
        if (volume == null || brightness == null) return;
        boolean car = syu.ready();
        int v = car ? syu.level() : audio.getStreamVolume(AudioManager.STREAM_MUSIC);
        volume.setMax(car ? SyuSound.MAX : audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
        if (!volume.isPressed()) volume.setProgress(v);
        volumeText.setText(String.valueOf(v));
        volumeIcon.setImageResource(v == 0 ? R.drawable.ic_mute : R.drawable.ic_volume);
        int b = Math.round(Settings.System.getInt(getContentResolver(),
                Settings.System.SCREEN_BRIGHTNESS, 255) * 100 / 255f);
        brightness.setEnabled(true);
        if (!brightness.isPressed()) brightness.setProgress(b);
        brightnessText.setText(b + "%");
    }
}
