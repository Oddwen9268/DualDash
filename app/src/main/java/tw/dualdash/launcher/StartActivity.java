package tw.dualdash.launcher;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

/**
 * App 清單裡的入口。改用 HOME 意圖開啟桌面，系統才會把它當成桌面：
 * 點功能列時不會蓋過上方的 App，也不會重複開出第二個桌面。
 */
public class StartActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        startActivity(home(this));
        finish();
    }

    static Intent home(Context c) {
        return new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_HOME)
                .setPackage(c.getPackageName())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }
}
