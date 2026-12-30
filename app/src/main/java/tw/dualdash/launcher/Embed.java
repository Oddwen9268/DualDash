package tw.dualdash.launcher;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.graphics.SurfaceTexture;
import android.os.Handler;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.TextureView;
import java.util.function.Consumer;
import rikka.shizuku.Shizuku;

/** 內嵌視窗的桌面端：連上 Shizuku、把兩個畫面框接到虛擬螢幕。 */
final class Embed {
    private static final int REQUEST = 71;
    static final String SHIZUKU = "moe.shizuku.privileged.api";
    /** 給設定頁顯示 */
    static volatile String status = "未啟用";

    private final Activity c;
    private final Handler h;
    private final Runnable changed;
    private final SurfaceTexture[] texture = new SurfaceTexture[2];
    private final Surface[] surface = new Surface[2];
    private final int[] width = new int[2], height = new int[2], display = {-1, -1};
    /** 目前不使用的屏，不建立螢幕 */
    private final boolean[] closed = new boolean[2];
    private IBinder service;
    private boolean listening, bound;
    private int dpi;

    Embed(Activity c, Handler h, Runnable changed) {
        this.c = c;
        this.h = h;
        this.changed = changed;
    }

    static boolean installed(Context c) {
        try {
            c.getPackageManager().getPackageInfo(SHIZUKU, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    boolean connected() {
        return service != null && service.isBinderAlive();
    }

    /** 虛擬螢幕編號；還沒準備好時為 -1 */
    int display(int slot) {
        return connected() ? display[slot] : -1;
    }

    // ---------- 連線 ----------

    private final Shizuku.OnBinderReceivedListener received = this::authorize;
    private final Shizuku.OnBinderDeadListener dead = () -> lost("Shizuku 已停止，等待重新啟動");
    private final Shizuku.OnRequestPermissionResultListener answered = (code, result) -> {
        if (code != REQUEST) return;
        if (result == PackageManager.PERMISSION_GRANTED) bind();
        else say("Shizuku 沒有授權給桌面");
    };

    void start(int dpi) {
        this.dpi = dpi;
        if (listening) return;
        listening = true;
        say(installed(c) ? "等待 Shizuku 啟動" : "尚未安裝 Shizuku");
        Shizuku.addBinderDeadListener(dead);
        Shizuku.addRequestPermissionResultListener(answered);
        Shizuku.addBinderReceivedListenerSticky(received); // Shizuku 已啟動時會立刻回呼
    }

    void stop() {
        if (!listening) return;
        listening = false;
        Shizuku.removeBinderReceivedListener(received);
        Shizuku.removeBinderDeadListener(dead);
        Shizuku.removeRequestPermissionResultListener(answered);
        if (bound) {
            try {
                Shizuku.unbindUserService(args(), link, true);
            } catch (RuntimeException e) {
                // Shizuku 已經不在了
            }
        }
        lost("未啟用");
    }

    private void authorize() {
        try {
            if (Shizuku.isPreV11()) {
                say("Shizuku 版本太舊");
            } else if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                bind();
            } else {
                say("等待你在 Shizuku 按允許");
                Shizuku.requestPermission(REQUEST);
            }
        } catch (RuntimeException e) {
            say("Shizuku 連線失敗：" + e);
        }
    }

    private Shizuku.UserServiceArgs args() {
        int version = 1;
        try {
            version = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionCode;
        } catch (PackageManager.NameNotFoundException e) {
            // 不會發生
        }
        return new Shizuku.UserServiceArgs(new ComponentName(c.getPackageName(), EmbedService.class.getName()))
                .daemon(false).processNameSuffix("embed").version(version);
    }

    private void bind() {
        if (bound) return;
        say("正在啟動內嵌服務");
        try {
            Shizuku.bindUserService(args(), link);
            bound = true;
        } catch (RuntimeException e) {
            say("內嵌服務啟動失敗：" + e);
        }
    }

    private final ServiceConnection link = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            h.post(() -> {
                if (!listening) return;
                service = binder;
                status = "已連線";
                for (int i = 0; i < 2; i++) show(i);
                changed.run();
            });
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            lost("內嵌服務中斷");
            h.postDelayed(() -> {
                if (listening && Shizuku.pingBinder()) authorize();
            }, 2000);
        }
    };

    private void lost(String why) {
        h.post(() -> {
            service = null;
            bound = false;
            display[0] = display[1] = -1;
            say(why);
        });
    }

    private void say(String what) {
        status = what;
        Windows.note("內嵌：" + what);
        h.post(changed);
    }

    // ---------- 畫面 ----------

    TextureView view(int slot) {
        TextureView v = new TextureView(c);
        v.setOpaque(false); // 還沒有畫面時，看得到後面的提示
        v.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override
            public void onSurfaceTextureAvailable(SurfaceTexture t, int w, int ht) {
                if (texture[slot] == null) {
                    texture[slot] = t;
                    surface[slot] = new Surface(t);
                } else if (texture[slot] != t) {
                    v.setSurfaceTexture(texture[slot]); // 沿用原本的，畫面才不會閃黑
                }
                width[slot] = w;
                height[slot] = ht;
                texture[slot].setDefaultBufferSize(w, ht);
                show(slot);
                changed.run();
            }

            @Override
            public void onSurfaceTextureSizeChanged(SurfaceTexture t, int w, int ht) {
                width[slot] = w;
                height[slot] = ht;
                resize(slot);
            }

            @Override
            public boolean onSurfaceTextureDestroyed(SurfaceTexture t) {
                return false; // 自己保留，下次接著用
            }

            @Override
            public void onSurfaceTextureUpdated(SurfaceTexture t) {}
        });
        return v;
    }

    void density(int dpi) {
        if (this.dpi == dpi) return;
        this.dpi = dpi;
        resize(0);
        resize(1);
    }

    private void show(int slot) {
        if (closed[slot] || !connected() || surface[slot] == null || width[slot] <= 0) return;
        try {
            display[slot] = call(EmbedService.CREATE, in -> {
                in.writeInt(slot);
                in.writeInt(width[slot]);
                in.writeInt(height[slot]);
                in.writeInt(dpi);
                surface[slot].writeToParcel(in, 0);
            }).number;
            Windows.note("內嵌：" + (slot == 0 ? "左屏" : "右屏") + "螢幕 #" + display[slot]);
        } catch (RuntimeException e) {
            display[slot] = -1;
            say("無法建立畫面：" + e.getMessage());
        }
    }

    /** 收起這一屏並關閉裡面的 App，不再佔用效能 */
    void close(int slot) {
        if (closed[slot]) return;
        closed[slot] = true;
        if (display(slot) < 0) return;
        quiet(EmbedService.CLOSE, in -> in.writeInt(slot));
        display[slot] = -1;
        Windows.note("內嵌：" + (slot == 0 ? "左屏" : "右屏") + "已關閉");
    }

    /** 完全停止 App，包含背景播放的音樂 */
    void stopApp(String pkg) {
        send(EmbedService.STOP, in -> in.writeString(pkg));
        Windows.note("內嵌：停止 " + pkg);
    }

    /** 重新使用這一屏 */
    void open(int slot) {
        if (!closed[slot]) return;
        closed[slot] = false;
        show(slot);
    }

    private void resize(int slot) {
        if (display(slot) < 0) return;
        quiet(EmbedService.RESIZE, in -> {
            in.writeInt(slot);
            in.writeInt(width[slot]);
            in.writeInt(height[slot]);
            in.writeInt(dpi);
        });
    }

    // ---------- 操作 ----------

    void touch(int slot, MotionEvent e) {
        if (display(slot) < 0) return;
        int n = e.getPointerCount();
        MotionEvent.PointerProperties[] p = new MotionEvent.PointerProperties[n];
        MotionEvent.PointerCoords[] at = new MotionEvent.PointerCoords[n];
        for (int i = 0; i < n; i++) {
            e.getPointerProperties(i, p[i] = new MotionEvent.PointerProperties());
            e.getPointerCoords(i, at[i] = new MotionEvent.PointerCoords());
        }
        // 重新產生事件，座標才會是框內的位置
        MotionEvent out = MotionEvent.obtain(e.getDownTime(), e.getEventTime(), e.getAction(), n, p, at,
                e.getMetaState(), e.getButtonState(), 1, 1, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
        send(EmbedService.TOUCH, in -> {
            in.writeInt(slot);
            out.writeToParcel(in, 0);
        });
        out.recycle();
    }

    void key(int slot, int code) {
        if (display(slot) < 0) return;
        send(EmbedService.KEY, in -> {
            in.writeInt(slot);
            in.writeInt(code);
        });
    }

    /** 把開著的 App 搬到指定螢幕（0 為主螢幕），內容不中斷 */
    boolean move(String pkg, int to) {
        Answer a = quiet(EmbedService.MOVE, in -> {
            in.writeString(pkg);
            in.writeInt(to);
        });
        return a != null && a.number == 1;
    }

    /** 指定螢幕目前最上層的套件名；查不到時回傳空字串 */
    String top(int display) {
        Answer a = quietText(EmbedService.TOP, in -> in.writeInt(display));
        return a == null || a.text == null ? "" : a.text;
    }

    String shellStart(String component, int display) {
        Answer a = quietText(EmbedService.START, in -> {
            in.writeString(component);
            in.writeInt(display);
        });
        return a == null ? "失敗" : a.text;
    }

    // ---------- 通訊 ----------

    private static final class Answer {
        int number;
        String text;
    }

    private Answer quiet(int code, Consumer<Parcel> write) {
        try {
            return call(code, write);
        } catch (RuntimeException e) {
            Windows.note("內嵌錯誤 " + code + "：" + e.getMessage());
            return null;
        }
    }

    private Answer quietText(int code, Consumer<Parcel> write) {
        try {
            return call(code, write, true);
        } catch (RuntimeException e) {
            Windows.note("內嵌錯誤 " + code + "：" + e.getMessage());
            return null;
        }
    }

    private Answer call(int code, Consumer<Parcel> write) {
        return call(code, write, false);
    }

    private Answer call(int code, Consumer<Parcel> write, boolean text) {
        IBinder s = service;
        if (s == null) throw new IllegalStateException("尚未連線");
        Parcel in = Parcel.obtain(), out = Parcel.obtain();
        try {
            write.accept(in);
            s.transact(code, in, out, 0);
            out.readException();
            Answer a = new Answer();
            if (text) a.text = out.readString();
            else a.number = out.readInt();
            return a;
        } catch (RemoteException e) {
            throw new IllegalStateException(e.toString());
        } finally {
            in.recycle();
            out.recycle();
        }
    }

    /** 不等回覆，觸控才會順 */
    private void send(int code, Consumer<Parcel> write) {
        IBinder s = service;
        if (s == null) return;
        Parcel in = Parcel.obtain();
        try {
            write.accept(in);
            s.transact(code, in, null, IBinder.FLAG_ONEWAY);
        } catch (RemoteException e) {
            lost("內嵌服務中斷");
        } finally {
            in.recycle();
        }
    }
}
