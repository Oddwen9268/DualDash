package tw.dualdash.launcher;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.List;

/** 使用者設定。App 以「套件名/Activity 名」記錄。 */
final class Store {
    /** 功能列最多放幾個 App；再多會擠壓音量與亮度滑桿 */
    static final int DOCK_MAX = 6;
    /** 每屏上方的快選最多幾個 */
    static final int TABS_MAX = 5;
    static final int MODE_WINDOW = 0, MODE_SPLIT = 1, MODE_FULL = 2, MODE_EMBED = 3;

    private final SharedPreferences p;

    Store(Context c) {
        p = c.getSharedPreferences("dash", Context.MODE_PRIVATE);
    }

    String get(String key) {
        return p.getString(key, null);
    }

    void set(String key, String value) {
        p.edit().putString(key, value).apply();
    }

    int getInt(String key) {
        return p.getInt(key, 0);
    }

    void setInt(String key, int value) {
        p.edit().putInt(key, value).apply();
    }

    PaneState panes() {
        return new PaneState(
                new String[] {get("pane0"), get("pane1")},
                new String[] {get("home0"), get("home1")});
    }

    void save(PaneState s) {
        p.edit().putString("pane0", s.now[0]).putString("pane1", s.now[1]).apply();
    }

    /** App 清單，依加入順序。key：dock 功能列、tabs0 左屏快選、tabs1 右屏快選 */
    List<String> list(String key) {
        List<String> out = new ArrayList<>();
        for (String id : p.getString(key, "").split("\n")) if (!id.isEmpty()) out.add(id);
        return out;
    }

    void add(String key, String app) {
        List<String> d = list(key);
        if (app == null || d.contains(app)) return;
        d.add(app);
        set(key, String.join("\n", d));
    }

    void remove(String key, String app) {
        List<String> d = list(key);
        d.remove(app);
        set(key, String.join("\n", d));
    }

    void addDock(String app, int side) {
        if (app == null) return;
        add("dock", app);
        setInt("side:" + app, side);
    }

    /** 第一次有快選列時（含從舊版更新），用預設 App 和功能列的 App 填入 */
    void fillTabs() {
        for (int i = 0; i < 2; i++) {
            String key = "tabs" + i;
            if (p.contains(key)) continue;
            set(key, "");
            add(key, get("home" + i));
            for (String app : list("dock")) if (side(app) == i && list(key).size() < TABS_MAX) add(key, app);
        }
    }

    /** 這個 App 預設開在哪一屏：0 左、1 右 */
    int side(String app) {
        return p.getInt("side:" + app, 1);
    }

    /** 選好 App 後寫入。key 為 pane0/1、home0/1 或 eq */
    void assign(String key, String app) {
        if (key.startsWith("pane")) {
            PaneState s = panes();
            s.put(key.charAt(4) - '0', app);
            save(s);
            add("tabs" + key.charAt(4), app);
        } else {
            set(key, app);
        }
    }

    /** 第一次啟動時，依名稱自動找出已安裝的 App；找不到就留空讓使用者指定。 */
    void firstRun(List<Apps.Entry> apps) {
        if (p.getBoolean("ready", false)) return;
        String music = Apps.find(apps, "com.spotify.music", "Spotify");
        addDock(Apps.find(apps, "com.phoenix.read", "红果", "紅果"), 1);
        addDock(Apps.find(apps, "com.google.android.youtube", "YouTube"), 1);
        addDock(music, 1);
        addDock(Apps.find(apps, null, "胎壓", "胎压", "TPMS"), 0);
        addDock(Apps.find(apps, null, "神盾"), 0);
        String nav = Apps.find(apps, "com.google.android.apps.maps", "導航", "导航", "地圖", "地图", "Maps");
        set("home0", nav);
        set("pane0", nav);
        set("home1", music);
        set("pane1", music);
        p.edit().putBoolean("ready", true).apply();
    }
}
