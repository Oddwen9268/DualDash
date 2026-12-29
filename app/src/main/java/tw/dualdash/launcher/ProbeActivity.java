package tw.dualdash.launcher;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import java.util.function.IntConsumer;

/**
 * 看不見、開了就關的畫面，只用來讀取系統目前的視窗編號。
 * 編號依序遞增，所以在開 App 前後各讀一次，就能知道 App 拿到的編號。
 */
public class ProbeActivity extends Activity {
    private static IntConsumer waiting;
    /** 分辨是哪一次讀取，避免把較早、晚到的編號當成這次的 */
    private static int serial;

    /** 完成後以主執行緒回呼 */
    static void read(Context c, IntConsumer result) {
        waiting = result;
        serial++;
        c.startActivity(new Intent(c, ProbeActivity.class).putExtra("n", serial).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_MULTIPLE_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
    }

    /** 兩次讀數之間若多了一個視窗，回傳它的編號；沒有則回傳 -1（App 沿用原本的視窗） */
    static int created(int before, int after) {
        return before >= 0 && after - before >= 2 ? before + 1 : -1;
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        int id = getTaskId();
        finish();
        if (waiting == null || getIntent().getIntExtra("n", -1) != serial) return;
        IntConsumer w = waiting;
        waiting = null;
        w.accept(id);
    }
}
