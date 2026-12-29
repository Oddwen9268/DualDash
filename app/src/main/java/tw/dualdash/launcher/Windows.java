package tw.dualdash.launcher;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.os.Handler;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 把 App 視窗放到指定範圍。
 *
 * startActivity 帶的範圍只對「新開的」視窗有效；已開著的 App 會沿用舊的位置和大小。
 * 要移動既有視窗得用 moveTaskToFront，它會套用新範圍而且不必重新載入 App，但需要知道視窗編號。
 */
final class Windows {
    private static final List<String> LOG = new ArrayList<>();

    /** 最近幾次開窗的紀錄，顯示在設定頁供排查 */
    static void note(String line) {
        LOG.add(line);
        if (LOG.size() > 8) LOG.remove(0);
    }

    static String log() {
        return LOG.isEmpty() ? "（尚無）" : String.join("\n", LOG);
    }

    private final Context c;
    private final Store store;
    private final Handler h;
    private final ActivityManager am;
    /** 這次執行期間確認過編號的 App */
    private final Set<String> known = new HashSet<>();
    /** 每次重新排版加一，讓前一輪還沒做完的步驟失效 */
    private int round;

    Windows(Context c, Store store, Handler h) {
        this.c = c;
        this.store = store;
        this.h = h;
        am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
    }

    void newRound() {
        round++;
    }

    /** 下次開啟時重新確認編號（視窗可能已被使用者從最近任務關掉） */
    void forget(String app) {
        known.remove(app);
    }

    /** 把已開著的視窗切成系統全螢幕；不知道編號時回傳 false。own 是它在框架裡的範圍 */
    boolean expand(String app, Rect own) {
        if (!known.contains(app) || own == null) return false;
        int id = store.getInt("task:" + app);
        note("放大 " + Apps.label(c, app) + " #" + id);
        try {
            am.moveTaskToFront(id, 0, Apps.options(c, own, true));
            return true;
        } catch (RuntimeException e) {
            note("放大失敗：" + e);
            return false;
        }
    }

    /** twice：App 可能正處於全螢幕，第一次只會切換模式，要再套一次範圍 */
    void place(String app, Rect r, boolean twice, Runnable done) {
        if (known.contains(app)) {
            move(app, store.getInt("task:" + app), r, twice);
            done.run();
            return;
        }
        read(before -> {
            if (!Apps.start(c, Apps.intent(app), r)) {
                done.run();
                return;
            }
            read(after -> {
                int id = ProbeActivity.created(before, after);
                note("開啟 " + Apps.label(c, app) + "：" + before + "→" + after + (id > 0 ? "，新視窗 " + id : "，沿用舊視窗"));
                if (id > 0) {
                    remember(app, id);
                    done.run();
                } else if (store.getInt("task:" + app) > 0) {
                    remember(app, store.getInt("task:" + app));
                    move(app, store.getInt("task:" + app), r, true);
                    done.run();
                } else {
                    openSeparately(app, r, after, done);
                }
            });
        });
    }

    /** App 早就開著、又不知道編號：試著另開一個新視窗 */
    private void openSeparately(String app, Rect r, int before, Runnable done) {
        Intent i = Apps.intent(app).addFlags(Intent.FLAG_ACTIVITY_MULTIPLE_TASK);
        Apps.start(c, i, r);
        read(after -> {
            int id = ProbeActivity.created(before, after);
            note("另開 " + Apps.label(c, app) + "：" + before + "→" + after + (id > 0 ? "，新視窗 " + id : "，失敗"));
            if (id > 0) {
                remember(app, id);
            } else {
                Toast.makeText(c, "請按右上角的最近任務，把「" + Apps.label(c, app) + "」關掉後再點一次，它才能貼齊框架",
                        Toast.LENGTH_LONG).show();
            }
            done.run();
        });
    }

    private void remember(String app, int id) {
        store.setInt("task:" + app, id);
        known.add(app);
    }

    private void move(String app, int id, Rect r, boolean twice) {
        note("移動 " + Apps.label(c, app) + " #" + id + " 到 " + r.toShortString());
        try {
            am.moveTaskToFront(id, 0, Apps.options(c, r));
            if (twice) am.moveTaskToFront(id, 0, Apps.options(c, r));
        } catch (RuntimeException e) {
            note("移動失敗：" + e);
            Toast.makeText(c, "無法移動視窗：" + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private interface Reading {
        void got(int id);
    }

    /** 讀目前的視窗編號；1.5 秒內沒結果就以 -1 繼續，不讓畫面卡住 */
    private void read(Reading next) {
        int mine = round;
        boolean[] answered = {false};
        Runnable late = () -> {
            if (answered[0] || mine != round) return;
            answered[0] = true;
            next.got(-1);
        };
        h.postDelayed(late, 1500);
        ProbeActivity.read(c, id -> h.post(() -> {
            h.removeCallbacks(late);
            if (answered[0] || mine != round) return;
            answered[0] = true;
            next.got(id);
        }));
    }
}
