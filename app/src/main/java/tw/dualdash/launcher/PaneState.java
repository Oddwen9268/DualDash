package tw.dualdash.launcher;

/** 左右兩屏目前放哪個 App。不依賴 Android，方便單獨測試。 */
final class PaneState {
    final String[] now;
    final String[] home;

    PaneState(String[] now, String[] home) {
        this.now = now;
        this.home = home;
    }

    private static boolean same(String a, String b) {
        return a != null && a.equals(b);
    }

    /** 把 app 放到指定屏；若另一屏正開著它，兩屏互換。 */
    void put(int pane, String app) {
        if (same(now[1 - pane], app)) now[1 - pane] = now[pane];
        now[pane] = app;
    }

    void swap() {
        String t = now[0];
        now[0] = now[1];
        now[1] = t;
    }
}
