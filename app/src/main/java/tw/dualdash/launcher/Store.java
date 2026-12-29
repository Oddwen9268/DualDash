package tw.dualdash.launcher;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.List;

/** 使用者設定。App 以「套件名/Activity 名」記錄。 */
final class Store {
    /** 功能列最多放幾個 App；再多會擠壓音量與亮度滑桿 */
    static final int DOCK_MAX = 6;
    static final int MODE_WINDOW = 0, MODE_SPLIT = 1, MODE_FULL = 2;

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

    /** 功能列上的 App，依加入順序 */
    List<String> dock() {
        List<String> out = new ArrayList<>();
        for (String id : p.getString("dock", "").split("\n")) if (!id.isEmpty()) out.add(id);
        return out;
    }

    void addDock(String app, int side) {
        List<String> d = dock();
        if (app == null || d.contains(app)) return;
        d.add(app);
        p.edit().putString("dock", String.join("\n", d)).putInt("side:" + app, side).apply();
    }

    void removeDock(String app) {
        List<String> d = dock();
        d.remove(app);
        p.edit().putString("dock", String.join("\n", d)).remove("side:" + app).apply();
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
