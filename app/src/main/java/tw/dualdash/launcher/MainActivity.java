package tw.dualdash.launcher;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.ActivityOptions;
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
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.TextureView;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 桌面本體：上方左右兩屏，下方功能列。 */
public class MainActivity extends Activity {
    /** 設定值是這裡的位置，只能往後加；{10, 0} 為只顯示左屏 */
    private static final float[][] RATIO = {{5, 5}, {6, 4}, {7, 3}, {3, 7}, {4, 6}, {10, 0}};
    /** 比例清單由上到下的順序 */
    private static final int[] RATIO_MENU = {5, 2, 1, 0, 4, 3};

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable settle = () -> arrange(false);
    private final FrameLayout[] slot = new FrameLayout[2];
    private Windows win;
    /** 目前真正顯示在左右兩屏的 App 與範圍；桌面剛啟動時為 null */
    private final String[] shown = new String[2];
    private final Rect[] shownAt = new Rect[2];
    private final String[] next = new String[2];
    /** 從某一屏放大成全螢幕的 App，回到桌面時要縮回去 */
    private String expanded;
    /** 我們自己把桌面叫到最上層的時間，用來和使用者按 Home 鍵區分 */
    private long selfHome;
    private boolean booted;
    /** 按了 Home 鍵但桌面還沒顯示完成，等 onStart 再處理 */
    private boolean coveredLater;
    /** 剛被換掉、等著關閉的 App */
    private final Set<String> closing = new HashSet<>();
    private final Runnable closeReplaced = this::closeReplaced;
    private String drawn;
    private FrameLayout screen;
    private Ui ui;
    private Store store;
    private PaneState panes;
    private AudioManager audio;
    private SyuSound syu;
    private EdgeGuard edge;
    private Embed embed;
    /** 最後碰過的那一屏，返回鍵要送給它 */
    private int lastPane = 1;
    private LinearLayout root;
    private final LinearLayout[] hint = new LinearLayout[2];
    private boolean builtEmbed;
    private int guard;
    private View gap;
    private PopupWindow menu;
    /** 使用者動過亮度滑桿後，就不再套用開機亮度 */
    private boolean dimmed;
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
        win = new Windows(this, store, handler);
        embed = new Embed(this, handler, this::embedChanged);
        store.firstRun(Apps.list(this, Intent.CATEGORY_LAUNCHER));
        store.fillTabs();
        getContentResolver().registerContentObserver(Settings.System.CONTENT_URI, true, systemChange);
        if (store.getInt("askedEmbed") == 0 && mode() == Store.MODE_WINDOW && Embed.installed(this)) {
            store.setInt("askedEmbed", 1); // 裝了 Shizuku 就自動改用內嵌視窗，之後可在設定裡改
            store.setInt("mode", Store.MODE_EMBED);
        }
        if (embedded()) embed.start(paneDpi());
        render();
        bootBrightness();
        Eq.apply(getApplicationContext());
        handler.postDelayed(() -> { // 開機時稍等系統就緒
            booted = true;
            arrange(true);
        }, 1500);
    }

    /** 按 Home 鍵：桌面會蓋到最上層，立刻把左右兩屏叫回來 */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (SystemClock.uptimeMillis() - selfHome < 1500) {
            selfHome = 0; // 是我們自己叫的，左右兩屏已經排好
            return;
        }
        if (!booted) return;
        handler.removeCallbacks(cancelRemove);
        handler.removeCallbacks(settle);
        removing = null;
        arrange(true);
    }

    /**
     * 從全螢幕 App 或選單返回時會走到這裡。左右兩屏一直都在原位，
     * 只需要把放大過的那個縮回去，其他完全不動，所以不會閃。
     */
    @Override
    protected void onStart() {
        super.onStart();
        started = true;
        handler.removeCallbacks(settle);
        if (booted) handler.postDelayed(settle, 60); // 若是按 Home 鍵，onNewIntent 會接手
    }

    /** 桌面被全螢幕 App 完全蓋住時，收起擋板，才不會擋到別的 App */
    @Override
    protected void onStop() {
        started = false;
        edge.hide();
        closeMenu();
        super.onStop();
    }

    @Override
    protected void onResume() {
        super.onResume();
        Eq.check(getApplicationContext());
        showLevels();
    }

    @Override
    protected void onDestroy() {
        win.newRound();
        syu.close();
        edge.hide();
        embed.stop();
        handler.removeCallbacksAndMessages(null);
        getContentResolver().unregisterContentObserver(systemChange);
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        // 桌面不因返回鍵關閉；內嵌視窗時，返回鍵送給最後碰過的那一屏
        if (!embedded()) return;
        embed.key(solo() ? 0 : lastPane, KeyEvent.KEYCODE_BACK);
        handler.removeCallbacks(settle);
        handler.postDelayed(settle, 700); // App 若因此關閉，再把它開回來
    }

    private int mode() {
        return store.getInt("mode");
    }

    /** 100%：只顯示左屏，右屏收起來 */
    private boolean solo() {
        return RATIO[store.getInt("ratio") % RATIO.length][1] == 0;
    }

    /** 只看左屏時連右屏的 App 也關掉；使用者選擇不關舊 App 時只收起來 */
    private boolean rightClosed() {
        return solo() && store.getInt("keepOld") == 0;
    }

    private boolean windows() {
        return mode() == Store.MODE_WINDOW && Apps.windowsReady(this);
    }

    // ---------- 內嵌視窗 ----------

    private boolean embedded() {
        return mode() == Store.MODE_EMBED;
    }

    private int paneDpi() {
        float[] scale = {1f, 0.85f, 0.7f};
        return Math.round(getResources().getDisplayMetrics().densityDpi * scale[store.getInt("scale") % 3]);
    }

    /** Shizuku 或畫面框的狀態改變 */
    private void embedChanged() {
        if (!booted) return;
        handler.removeCallbacks(settle);
        handler.postDelayed(settle, 100);
    }

    private void arrangeEmbed() {
        if (!started) return;
        noteOpened();
        embed.density(paneDpi());
        if (rightClosed()) {
            embed.close(1);
            String right = panes.now[1]; // 剛才還開著的才需要停
            if (right != null && (right.equals(shown[0]) || right.equals(shown[1]))) {
                String pkg = ComponentName.unflattenFromString(right).getPackageName();
                if (panes.now[0] == null || !panes.now[0].startsWith(pkg + "/")) embed.stopApp(pkg);
            }
        } else {
            embed.open(1);
        }
        for (String old : shown) {
            if (old != null && gone(old)) closing.add(old);
        }
        closing.removeIf(app -> !gone(app));
        if (rightClosed()) shown[1] = null;
        next[0] = shown[0];
        next[1] = shown[1];
        boolean both = true;
        for (int i = 0; i < (solo() ? 1 : 2); i++) both &= fill(i);
        shown[0] = next[0];
        shown[1] = next[1];
        if (both) expanded = null;
        if (!closing.isEmpty() && store.getInt("keepOld") == 0) {
            handler.removeCallbacks(closeReplaced);
            handler.postDelayed(closeReplaced, 2500);
        }
    }

    /** 確認這一屏正在顯示該顯示的 App；已經是的話什麼都不做，所以不會閃 */
    private boolean fill(int i) {
        String app = panes.now[i];
        int screenId = embed.display(i);
        if (screenId < 0) return false;
        if (Apps.label(this, app) == null) return true;
        String pkg = ComponentName.unflattenFromString(app).getPackageName();
        if (app.equals(shown[i]) && pkg.equals(embed.top(screenId))) return true;
        // 原本就在某一屏的（全螢幕返回、左右對調）直接搬過來，內容不中斷
        boolean open = app.equals(expanded) || app.equals(shown[0]) || app.equals(shown[1]);
        if (!(open && embed.move(pkg, screenId))) Apps.startOn(this, Apps.intent(app), screenId);
        Windows.note("內嵌 " + Apps.label(this, app) + " → #" + screenId);
        next[i] = app;
        handler.postDelayed(() -> {
            if (!started || !app.equals(panes.now[i]) || embed.display(i) != screenId) return;
            String top = embed.top(screenId);
            if (top.equals(pkg)) return;
            Windows.note((i == 0 ? "左屏" : "右屏") + "改用備用方式，目前是「" + top + "」：" + embed.shellStart(app, screenId));
        }, 3000);
        return true;
    }

    private void noteOpened() {
        String opened = store.get("opened"); // 從「主畫面」清單全螢幕開啟的 App
        if (opened == null) return;
        store.set("opened", null);
        if (opened.equals(shown[0]) || opened.equals(shown[1])) expanded = opened;
    }

    // ---------- 開啟 App ----------

    /**
     * 讓畫面符合設定：只移動有變動的那一屏，沒變的不碰。
     * covered 表示桌面剛蓋到最上層，兩屏都要重新叫到前面。
     */
    private void arrange(boolean covered) {
        if (renderIfChanged()) {
            // 等新版面排好，才量得到範圍
            handler.postDelayed(() -> arrangeNow(covered), 50);
        } else {
            arrangeNow(covered);
        }
    }

    private void arrangeNow(boolean covered) {
        if (embedded()) {
            arrangeEmbed();
            return;
        }
        if (!windows()) return;
        if (!started) {
            coveredLater |= covered;
            return;
        }
        if (askEdgeOnce()) return;
        covered |= coveredLater;
        coveredLater = false;
        noteOpened();
        boolean solo = solo();
        Rect[] at = {area(slot[0]), area(slot[1])};
        if (at[0].isEmpty() || (!solo && at[1].isEmpty())) return;
        if (solo) {
            at[1] = new Rect(at[0].right, at[0].top, at[0].right, at[0].bottom);
            if (rightClosed() && shown[1] != null) {
                closing.add(shown[1]);
                shown[1] = null;
            }
            shownAt[1] = null; // 右屏再出現時要重新放到前面
        }
        for (String old : shown) {
            if (old != null && gone(old)) closing.add(old);
        }
        closing.removeIf(app -> !gone(app));
        if (!closing.isEmpty() && !covered && store.getInt("keepOld") == 0) {
            // 自由視窗被蓋住仍會持續運算。把桌面墊到舊 App 上面，它才會停下來
            selfHome = SystemClock.uptimeMillis();
            startActivity(StartActivity.home(this), ActivityOptions.makeCustomAnimation(this, 0, 0).toBundle());
            covered = true;
        }
        edge.show(EdgeGuard.around(at[0], at[1], area(screen).right, guard));
        win.newRound();
        boolean all = covered;
        String big = expanded;
        expanded = null;
        // 按返回離開全螢幕時，App 可能已經結束，要重新確認它的視窗
        if (big != null && !all) win.forget(big);
        Runnable done = () -> {
            if (closing.isEmpty()) return;
            handler.removeCallbacks(closeReplaced);
            handler.postDelayed(closeReplaced, 2500);
        };
        placePane(0, at[0], all, big, () -> {
            if (solo) done.run();
            else placePane(1, at[1], all, big, done);
        });
    }

    private void placePane(int i, Rect r, boolean all, String big, Runnable done) {
        String app = panes.now[i];
        boolean moved = !r.equals(shownAt[i]) || app == null || !app.equals(shown[i]);
        if (Apps.label(this, app) == null || !(all || moved || app.equals(big))) {
            done.run();
            return;
        }
        win.place(app, r, moved, () -> {
            shown[i] = app;
            shownAt[i] = r;
            done.run();
        });
    }

    private boolean askEdgeOnce() {
        if (EdgeGuard.allowed(this) || store.getInt("askedEdge") != 0) return false;
        store.setInt("askedEdge", 1); // 只主動問一次，之後可在設定裡開
        Toast.makeText(this, "請允許「顯示在其他應用程式上層」，視窗邊界才不會被拉動，再按 Home 鍵回來", Toast.LENGTH_LONG).show();
        Apps.start(this, EdgeGuard.permission(this), null);
        return true;
    }

    private void openSplit() {
        if (Apps.label(this, panes.now[0]) == null || Apps.label(this, panes.now[1]) == null) return;
        startActivity(new Intent(this, SplitActivity.class)
                .putExtra("left", panes.now[0]).putExtra("right", panes.now[1])
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
    }

    private static Rect area(View v) {
        int[] at = new int[2];
        v.getLocationOnScreen(at);
        return new Rect(at[0], at[1], at[0] + v.getWidth(), at[1] + v.getHeight());
    }

    /**
     * 全螢幕開啟。如果它正顯示在左屏或右屏，就把那個視窗直接放大，內容不中斷；
     * 按返回或 Home 鍵回到桌面時會縮回原位。
     */
    private void openFull(String app) {
        if (Apps.label(this, app) == null) return;
        handler.removeCallbacks(settle);
        int i = app.equals(shown[0]) ? 0 : app.equals(shown[1]) ? 1 : -1;
        if (embedded() && i >= 0 && embed.display(i) >= 0) {
            expanded = app;
            String pkg = ComponentName.unflattenFromString(app).getPackageName();
            if (!embed.move(pkg, 0)) Apps.start(this, Apps.intent(app), null);
            handler.postDelayed(() -> { // 沒有順利放大時改用一般方式
                if (started && app.equals(expanded)) Apps.start(this, Apps.intent(app), null);
            }, 3500);
            return;
        }
        if (!windows() || i < 0) {
            Apps.start(this, Apps.intent(app), null);
            return;
        }
        expanded = app;
        edge.hide();
        win.newRound();
        if (!win.expand(app, shownAt[i])) {
            Apps.start(this, Apps.intent(app), null);
            return;
        }
        handler.postDelayed(() -> { // 視窗已被關掉時不會有反應，改用一般方式開啟
            if (started && app.equals(expanded)) Apps.start(this, Apps.intent(app), null);
        }, 3500);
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

    /** 點每屏上方的快選：在那一屏換 App。左右兩屏只會從這裡改變 */
    private void tapTab(int i, String app) {
        if (handledRemove("tabs" + i, app)) return;
        if (app.equals(panes.now[i])) { // 點目前的 App：重新貼齊框架
            shownAt[i] = null;
            if (embedded()) shown[i] = null;
        }
        panes.put(i, app);
        store.save(panes);
        if (windows() || embedded()) {
            arrange(false);
        } else {
            render();
            if (mode() == Store.MODE_SPLIT) openSplit();
            else Apps.start(this, Apps.intent(app), null);
        }
    }

    /** 點功能列：一律全螢幕，不影響左右兩屏 */
    private void tapDock(String app) {
        if (!handledRemove("dock", app)) openFull(app);
    }

    private boolean gone(String app) {
        return app != null && !app.equals(panes.now[0]) && (rightClosed() || !app.equals(panes.now[1]));
    }

    /** 只會關掉已停在背景的程序；正在播音樂或導航中的 App 系統不會關 */
    private void closeReplaced() {
        ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
        for (String app : closing) {
            ComponentName c = ComponentName.unflattenFromString(app);
            if (c != null && gone(app)) am.killBackgroundProcesses(c.getPackageName());
        }
        closing.clear();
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

    /** 內容真的有變才重畫，避免無謂的閃動 */
    private boolean renderIfChanged() {
        String now = signature();
        if (now.equals(drawn)) return false;
        render();
        return true;
    }

    private String signature() {
        PaneState p = store.panes();
        return p.now[0] + "\t" + p.now[1] + "\t" + store.getInt("ratio") + "\t" + store.getInt("mode") + "\t"
                + (embedded() ? Embed.status : "") + "\t"
                + store.list("dock") + store.list("tabs0") + store.list("tabs1") + removing + Eq.on(store);
    }

    private void render() {
        panes = store.panes();
        drawn = signature();
        float[] ratio = RATIO[store.getInt("ratio") % RATIO.length];
        if (root == null || builtEmbed != embedded()) {
            build();
        } else {
            root.removeViewAt(2);
            root.removeViewAt(0);
        }

        LinearLayout bar = new LinearLayout(this);
        bar.addView(tabs(0), new LinearLayout.LayoutParams(0, -1, 1));
        bar.addView(tools(ratio), ui.lp(-2, -1));
        if (ratio[1] > 0) bar.addView(tabs(1), new LinearLayout.LayoutParams(0, -1, 1));
        root.addView(bar, 0, ui.lp(-1, 56));

        for (int i = 0; i < 2; i++) {
            slot[i].setLayoutParams(new LinearLayout.LayoutParams(0, -1, ratio[i]));
            slot[i].setVisibility(ratio[i] > 0 ? View.VISIBLE : View.GONE);
            updateHint(i);
        }
        gap.setVisibility(ratio[1] > 0 ? View.VISIBLE : View.GONE);

        LinearLayout.LayoutParams d = ui.lp(-1, 116);
        d.topMargin = guard;
        root.addView(dock(), 2, d);
        showLevels();
    }

    /** 建立固定不動的外框；左右兩屏建立後就不再重建，換 App 時才不會閃 */
    private void build() {
        builtEmbed = embedded();
        if (builtEmbed) {
            edge.hide();
            embed.start(paneDpi());
        } else {
            embed.stop();
        }
        shown[0] = shown[1] = null;
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        FrameLayout frame = new FrameLayout(this);
        screen = frame;
        frame.setFitsSystemWindows(true); // 避開車機原廠的狀態列與導覽列
        FrameLayout.LayoutParams fill = new FrameLayout.LayoutParams(-1, -1);
        fill.setMargins(ui.px(12), ui.px(8), ui.px(12), ui.px(12));
        frame.addView(root, fill);

        // 系統在自由視窗外圍 30dp 內會攔截觸控（用來拖拉大小），按鈕都要離開這個範圍；內嵌視窗沒有這個問題
        guard = builtEmbed ? ui.px(12)
                : Math.max(ui.px(12), (int) Math.ceil(getResources().getDisplayMetrics().density * 30) + 4);

        LinearLayout top = new LinearLayout(this);
        top.addView(paneView(0), new LinearLayout.LayoutParams(0, -1, 1));
        gap = new View(this);
        top.addView(gap, new LinearLayout.LayoutParams(guard, -1)); // 兩個視窗的感應區不重疊
        top.addView(paneView(1), new LinearLayout.LayoutParams(0, -1, 1));
        LinearLayout.LayoutParams t = new LinearLayout.LayoutParams(-1, 0, 1);
        t.topMargin = guard;
        root.addView(new View(this), 0, ui.lp(-1, 56)); // 先佔位，render 會換掉
        root.addView(top, t);
        root.addView(new View(this), ui.lp(-1, 116));
        root.removeViewAt(2);
        root.removeViewAt(0);
        setContentView(frame);
    }

    private View paneView(int i) {
        FrameLayout body = new FrameLayout(this);
        body.setBackground(ui.box(Ui.PANEL, 22));
        body.setClipToOutline(true);
        hint[i] = new LinearLayout(this);
        body.addView(hint[i], new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        if (builtEmbed) {
            TextureView v = embed.view(i);
            v.setOnTouchListener((x, e) -> {
                // 還沒連上或還沒選 App：讓下面的提示可以點
                if (embed.display(i) < 0 || panes.now[i] == null) return false;
                lastPane = i;
                embed.touch(i, e);
                return true;
            });
            body.addView(v, new FrameLayout.LayoutParams(-1, -1));
        }
        body.setOnClickListener(x -> tapEmpty(i));
        slot[i] = body;
        return body;
    }

    private void updateHint(int i) {
        String name = Apps.label(this, panes.now[i]);
        String say = name == null ? "點一下選擇 App" : "點一下開啟";
        if (name != null && embedded()) say = embed.connected() ? "開啟中" : Embed.status;
        hint[i].removeAllViews();
        hint[i].addView(ui.tile(name == null ? getDrawable(R.drawable.ic_add) : Apps.icon(this, panes.now[i]), say, 96, 24));
        hint[i].animate().cancel();
        hint[i].setAlpha(1);
        if (name != null && (windows() || embed.connected())) { // 畫面出現前先保持空白，避免圖示一閃而過
            hint[i].setAlpha(0);
            hint[i].animate().alpha(1).setStartDelay(3000).setDuration(300);
        }
    }

    /** 點到空的框：代表 App 還沒開、視窗不在了，或 Shizuku 還沒連上 */
    private void tapEmpty(int i) {
        String app = panes.now[i];
        if (Apps.label(this, app) == null) {
            pick("pane" + i);
        } else if (mode() == Store.MODE_SPLIT) {
            openSplit();
        } else if (embedded()) {
            Intent shizuku = getPackageManager().getLaunchIntentForPackage(Embed.SHIZUKU);
            if (shizuku != null) Apps.start(this, shizuku, null);
            else Toast.makeText(this, "內嵌視窗需要先安裝並啟動 Shizuku，或到設定改用雙視窗", Toast.LENGTH_LONG).show();
        } else if (windows()) {
            win.forget(app);
            shown[i] = null;
            arrange(false);
        } else {
            Apps.start(this, Apps.intent(app), null);
        }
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
        return row;
    }

    /** 上方中間：左右對調、比例、桌面設定、車機設定 */
    private View tools(float[] ratio) {
        LinearLayout v = new LinearLayout(this);
        v.setPadding(ui.px(14), 0, ui.px(20), 0);

        View swap = ui.iconButton(R.drawable.ic_swap, "左右對調", 64, 56);
        swap.setOnClickListener(x -> {
            panes.swap();
            store.save(panes);
            arrange(false);
        });
        TextView size = ui.text(ratioName(ratio), 22, Ui.TEXT);
        size.setBackground(ui.tap(Ui.BUTTON, 14));
        size.setContentDescription("切換左右比例");
        size.setOnClickListener(x -> {
            // 自由視窗會蓋住桌面的清單，那個模式維持點一下換下一個
            if (embedded()) openRatioMenu(size);
            else setRatio((store.getInt("ratio") + 1) % RATIO.length);
        });
        View settings = ui.iconButton(R.drawable.ic_settings, "桌面設定", 64, 56);
        settings.setOnClickListener(x -> pick("settings"));

        View car = ui.iconButton(R.drawable.ic_gear, "車機設定", 64, 56);
        car.setOnClickListener(x -> Apps.start(this, Apps.carSettings(this), null));

        for (View b : new View[] {swap, size, settings, car}) {
            LinearLayout.LayoutParams p = ui.lp(64, 56);
            p.leftMargin = ui.px(6);
            v.addView(b, p);
        }
        return v;
    }

    private static String ratioName(float[] r) {
        return r[1] == 0 ? "100%" : (int) r[0] + ":" + (int) r[1];
    }

    private void setRatio(int index) {
        store.setInt("ratio", index);
        arrange(false);
    }

    private void closeMenu() {
        if (menu != null) menu.dismiss();
        menu = null;
    }

    /** 比例清單：每一列左邊是示意圖，右邊是名稱 */
    private void openRatioMenu(View under) {
        closeMenu();
        int now = store.getInt("ratio") % RATIO.length;
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(ui.px(10), ui.px(10), ui.px(10), ui.px(10));
        for (int index : RATIO_MENU) {
            float[] r = RATIO[index];
            LinearLayout line = new LinearLayout(this);
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setPadding(ui.px(18), 0, ui.px(18), 0);
            line.setBackground(ui.tap(index == now ? Ui.ACTIVE : Ui.BUTTON, 14));
            LinearLayout sketch = new LinearLayout(this);
            for (int i = 0; i < 2; i++) {
                if (r[i] == 0) continue;
                View part = new View(this);
                part.setBackground(ui.box(i == 0 ? Ui.ACCENT : Ui.MUTED, 4));
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -1, r[i]);
                if (i == 1) p.leftMargin = ui.px(4);
                sketch.addView(part, p);
            }
            line.addView(sketch, ui.lp(72, 34));
            TextView name = ui.text(r[1] == 0 ? "100%　只看左屏" : ratioName(r), 24, Ui.TEXT);
            name.setGravity(Gravity.START);
            name.setPadding(ui.px(20), 0, 0, 0);
            line.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
            line.setOnClickListener(x -> {
                closeMenu();
                setRatio(index);
            });
            LinearLayout.LayoutParams p = ui.lp(-1, 68);
            p.bottomMargin = ui.px(6);
            list.addView(line, p);
        }
        menu = new PopupWindow(list, ui.px(300), -2, true); // 點旁邊或按返回會關閉
        menu.setBackgroundDrawable(ui.box(Ui.PANEL, 20));
        menu.setElevation(ui.px(16));
        menu.showAsDropDown(under, 0, ui.px(8));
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
            boolean active = app.equals(panes.now[0]) || (!solo() && app.equals(panes.now[1]));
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
        dockButton(v, getDrawable(R.drawable.ic_eq), "音效", Eq.on(store) ? Ui.ACTIVE : Ui.PANEL,
                () -> pick("sound"), this::openEqualizer);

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
        brightness = slider(v, "亮度", 10, 100, percent -> {
            dimmed = true;
            setBrightness(percent);
        });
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

    /** 每次開機套用一次。主機服務可能晚一點才就緒或自己改回去，所以分幾次送 */
    private void bootBrightness() {
        int boot = Settings.Global.getInt(getContentResolver(), Settings.Global.BOOT_COUNT, 0);
        if (boot != 0 && boot == store.getInt("lastBoot")) return; // 只是桌面重新啟動
        store.setInt("lastBoot", boot);
        int percent = PanelActivity.BOOT_BRIGHT[store.getInt("bootBright") % PanelActivity.BOOT_BRIGHT.length];
        if (percent < 0) return;
        for (int wait : new int[] {2000, 6000, 15000}) {
            handler.postDelayed(() -> {
                if (dimmed || (!syu.canDim() && !Settings.System.canWrite(this))) return;
                setBrightness(percent);
                showLevels();
            }, wait);
        }
    }

    private void setBrightness(int percent) {
        if (syu.canDim()) { // 方易通的背光由主機服務控制，Android 的亮度值不一定有作用
            syu.setBright(percent);
            brightnessText.setText(percent + "%");
            if (!Settings.System.canWrite(this)) return;
        }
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
        int b = syu.bright();
        if (b < 0) b = Math.round(Settings.System.getInt(getContentResolver(),
                Settings.System.SCREEN_BRIGHTNESS, 255) * 100 / 255f);
        brightness.setEnabled(true);
        if (!brightness.isPressed()) brightness.setProgress(b);
        brightnessText.setText(b + "%");
    }
}
