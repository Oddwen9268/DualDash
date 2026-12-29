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
 * 方易通主機的喇叭音量（狀態列 DSP 旁的數字）。由系統服務 com.syu.ms 控制，和 Android 媒體音量無關。
 * 沒有公開文件；介面名稱與代碼取自多個開源專案的一致結果（見 README）。
 */
final class SyuSound {
    static final int MAX = 36;
    /** 給設定頁顯示用；-1 表示還沒收到主機回報 */
    static volatile int reported = -1;

    private static final String TOOLKIT = "com.syu.ipc.IRemoteToolkit";
    private static final String MODULE = "com.syu.ipc.IRemoteModule";
    private static final String CALLBACK = "com.syu.ipc.IModuleCallback";
    private static final int SOUND_MODULE = 4;
    private static final int CMD_VOLUME = 0, TOGGLE_MUTE = -5;
    private static final int ON_VOLUME = 2, ON_MUTE = 3;
    private static final int STEP_MS = 70;

    private final Context c;
    private final Handler h;
    private final Runnable changed;
    private IBinder sound;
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
            listen(4, ON_VOLUME);
            listen(4, ON_MUTE);
        }
        if (bound) c.unbindService(link);
        bound = false;
        sound = null;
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
        send(TOGGLE_MUTE);
        changed.run();
    }

    private final Runnable ramp = new Runnable() {
        @Override
        public void run() {
            if (!ready() || level == target) return;
            level = target < level ? target : level + 1;
            send(level);
            changed.run();
            if (level != target) h.postDelayed(this, STEP_MS);
        }
    };

    private final ServiceConnection link = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder toolkit) {
            Parcel in = Parcel.obtain(), out = Parcel.obtain();
            try {
                in.writeInterfaceToken(TOOLKIT);
                in.writeInt(SOUND_MODULE);
                toolkit.transact(1, in, out, 0);
                out.readException();
                IBinder m = out.readStrongBinder();
                // 介面名稱不符就不使用，改回 Android 音量
                if (m == null || !MODULE.equals(m.getInterfaceDescriptor())) return;
                sound = m;
                listen(3, ON_VOLUME);
                listen(3, ON_MUTE);
            } catch (RemoteException | RuntimeException e) {
                sound = null;
            } finally {
                in.recycle();
                out.recycle();
            }
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            sound = null;
            level = -1;
            reported = -1;
            changed.run();
        }
    };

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
        }
        changed.run();
    }

    /** op：3 註冊、4 取消註冊 */
    private void listen(int op, int what) {
        Parcel in = Parcel.obtain(), out = Parcel.obtain();
        try {
            in.writeInterfaceToken(MODULE);
            in.writeStrongBinder(callback);
            in.writeInt(what);
            if (op == 3) in.writeInt(1); // 註冊後立刻回報目前數值
            sound.transact(op, in, out, 0);
            out.readException();
        } catch (RemoteException | RuntimeException e) {
            // 服務可能已結束；之後會走 Android 音量
        } finally {
            in.recycle();
            out.recycle();
        }
    }

    private void send(int value) {
        if (sound == null) return;
        Parcel in = Parcel.obtain(), out = Parcel.obtain();
        try {
            in.writeInterfaceToken(MODULE);
            in.writeInt(CMD_VOLUME);
            in.writeIntArray(new int[] {value});
            in.writeFloatArray(null);
            in.writeStringArray(null);
            sound.transact(1, in, out, 0);
            out.readException();
        } catch (RemoteException | RuntimeException e) {
            sound = null;
        } finally {
            in.recycle();
            out.recycle();
        }
    }
}
