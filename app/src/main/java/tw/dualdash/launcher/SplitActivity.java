package tw.dualdash.launcher;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

/** 備用模式：桌面本身不能進分割畫面，所以由這個過場畫面觸發系統分割畫面。 */
public class SplitActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        String left = getIntent().getStringExtra("left"), right = getIntent().getStringExtra("right");
        if (left == null || right == null) {
            finish();
            return;
        }
        Handler h = new Handler(Looper.getMainLooper());
        h.postDelayed(() -> open(Apps.intent(right).addFlags(Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)), 400);
        h.postDelayed(() -> {
            if (!isInMultiWindowMode())
                Toast.makeText(this, "這台車機沒有進入分割畫面，請改用其他顯示模式", Toast.LENGTH_LONG).show();
            open(Apps.intent(left));
            finish();
        }, 2000);
    }

    private void open(Intent i) {
        try {
            startActivity(i);
        } catch (Exception e) {
            Toast.makeText(this, "無法開啟：" + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }
}
