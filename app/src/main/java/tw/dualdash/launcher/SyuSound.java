package tw.dualdash.launcher;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;

/**
 * 方易通主機的喇叭音量（狀態列 DSP 旁的數字）與螢幕背光。
 * 由系統服務 com.syu.ms 控制，和 Android 媒體音量、Android 亮度設定無關。
 * 沒有公開文件；介面名稱與代碼取自多個開源專案的一致結果（見 README）。
 */
final class SyuSound {
    static final int MAX = 36;
    /** 給設定頁顯示用；-1 表示還沒收到主機回報 */
    static volatile int reported = -1, reportedBright = -1;

    private static final String TOOLKIT = "com.syu.ipc.IRemoteToolkit";
    private static final String MODULE = "com.syu.ipc.IRemoteModule";
    private static final String CALLBACK = "com.syu.ipc.IModuleCallback";
    private static final int MAIN_MODULE = 0, SOUND_MODULE = 4;
    private static final int CMD_VOLUME = 0, TOGGLE_MUTE = -5;
    private static final int ON_VOLUME = 2, ON_MUTE = 3;
    /** 主模組：亮度 0～100 */
    private static final int CMD_BRIGHT = 10, ON_BRIGHT = 31;
    private static final int STEP_MS = 70;

    private final Context c;
    private final Handler h;
    private final Runnable changed;
    private IBinder sound, main;
    private int bright = -1;
    private boolean bound;
    private int level = -1, target;
    private boolean muted;

    SyuSound(Context c, Handler h, Runnable changed) {
        this.c = c;
        this.h = h;
        this.changed = changed;
    }

    /** 收到主機回報的音量後才算可用，避免誤判 */
    boolean ready() {
        return sound != null && level >= 0;
    }

    int level() {
        return muted ? 0 : level;
    }

    /** 能不能透過主機調整亮度 */
    boolean canDim() {
        return main != null;
    }

    /** 主機目前的亮度；還不知道時為 -1 */
    int bright() {
        return main == null ? -1 : bright;
    }

    void setBright(int percent) {
        bright = Math.max(10, Math.min(100, percent)); // 7870 設成 0 會整個黑掉
        if (!send(main, CMD_BRIGHT, bright)) main = null;
    }

    void connect() {
        try {
            bound = c.bindService(new Intent("com.syu.ms.toolkit").setPackage("com.syu.ms"), link,
                    Context.BIND_AUTO_CREATE);
        } catch (RuntimeException e) {
            bound = false;
        }
    }

    void close() {
        h.removeCallbacks(ramp);
        if (sound != null) {
            listen(sound, 4, ON_VOLUME);
            listen(sound, 4, ON_MUTE);
        }
        if (main != null) listen(main, 4, ON_BRIGHT);
        if (bound) c.unbindService(link);
        bound = false;
        sound = main = null;
    }

    /** 調小立即生效；調大則一格一格上去，避免誤觸滑桿時突然爆音 */
    void set(int value) {
        target = Math.max(0, Math.min(MAX, value));
        if (muted && target > 0) toggleMute();
        h.removeCallbacks(ramp);
        ramp.run();
    }

    void toggleMute() {
        muted = !muted;
        volume(TOGGLE_MUTE);
        changed.run();
    }

    private final Runnable ramp = new Runnable() {
        @Override
        public void run() {
            if (!ready() || level == target) return;
            level = target < level ? target : level + 1;
            volume(level);
            changed.run();
            if (level != target) h.postDelayed(this, STEP_MS);
        }
    };

    private final ServiceConnection link = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder toolkit) {
            sound = module(toolkit, SOUND_MODULE);
            if (sound != null) {
                listen(sound, 3, ON_VOLUME);
                listen(sound, 3, ON_MUTE);
            }
            main = module(toolkit, MAIN_MODULE);
            if (main != null) listen(main, 3, ON_BRIGHT);
            changed.run();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            sound = main = null;
            level = bright = -1;
            reported = reportedBright = -1;
            changed.run();
        }
    };

    /** 取得主機的功能模組；介面名稱不符就不使用，改走 Android 的音量與亮度 */
    private static IBinder module(IBinder toolkit, int code) {
        Parcel in = Parcel.obtain(), out = Parcel.obtain();
        try {
            in.writeInterfaceToken(TOOLKIT);
            in.writeInt(code);
            toolkit.transact(1, in, out, 0);
            out.readException();
            IBinder m = out.readStrongBinder();
            return m != null && MODULE.equals(m.getInterfaceDescriptor()) ? m : null;
        } catch (RemoteException | RuntimeException e) {
            return null;
        } finally {
            in.recycle();
            out.recycle();
        }
    }

    private final Binder callback = new Binder() {
        @Override
        protected boolean onTransact(int code, Parcel in, Parcel out, int flags) throws RemoteException {
            if (code != 1) return super.onTransact(code, in, out, flags);
            in.enforceInterface(CALLBACK);
            int what = in.readInt();
            int[] v = in.createIntArray();
            if (v != null && v.length > 0) h.post(() -> update(what, v[0]));
            if (out != null) out.writeNoException();
            return true;
        }
    };

    private void update(int what, int value) {
        if (what == ON_VOLUME && value >= 0 && value <= MAX) {
            reported = value;
            // 正在逐格調整時，忽略較慢回來的舊數值
            if (level < 0 || level == target) {
                level = value;
                target = value;
            }
        } else if (what == ON_MUTE) {
            muted = value != 0;
        } else if (what == ON_BRIGHT && value >= 0 && value <= 100) {
            bright = reportedBright = value;
        }
        changed.run();
    }

    /** op：3 註冊、4 取消註冊 */
    private void listen(IBinder module, int op, int what) {
        Parcel in = Parcel.obtain(), out = Parcel.obtain();
        try {
            in.writeInterfaceToken(MODULE);
            in.writeStrongBinder(callback);
            in.writeInt(what);
            if (op == 3) in.writeInt(1); // 註冊後立刻回報目前數值
            module.transact(op, in, out, 0);
            out.readException();
        } catch (RemoteException | RuntimeException e) {
            // 服務可能已結束；之後會走 Android 音量
        } finally {
            in.recycle();
            out.recycle();
        }
    }

    private void volume(int value) {
        if (!send(sound, CMD_VOLUME, value)) sound = null;
    }

    /** 送出指令；服務不在時回傳 false */
    private static boolean send(IBinder module, int cmd, int value) {
        if (module == null) return false;
        Parcel in = Parcel.obtain(), out = Parcel.obtain();
        try {
            in.writeInterfaceToken(MODULE);
            in.writeInt(cmd);
            in.writeIntArray(new int[] {value});
            in.writeFloatArray(null);
            in.writeStringArray(null);
            module.transact(1, in, out, 0);
            out.readException();
            return true;
        } catch (RemoteException | RuntimeException e) {
            return false;
        } finally {
            in.recycle();
            out.recycle();
        }
    }
}
