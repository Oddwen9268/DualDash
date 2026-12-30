package tw.dualdash.launcher;

import android.app.ActivityManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.ContextWrapper;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.os.Binder;
import android.os.Parcel;
import android.os.RemoteException;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.List;

/**
 * 由 Shizuku 以 shell 身分執行，和桌面分屬不同程序。
 * 負責建立虛擬螢幕（畫在桌面的框裡）、把 App 搬到上面，以及轉送觸控。只有桌面拿得到這個 Binder。
 */
public final class EmbedService extends Binder {
    static final int CREATE = 1, RESIZE = 2, TOUCH = 4, KEY = 5, MOVE = 6, TOP = 7, START = 8, CLOSE = 9, STOP = 10;
    /** Shizuku 要求結束服務時使用的固定代碼 */
    private static final int DESTROY = 16777115;
    private static final String SHELL = "com.android.shell";

    private final VirtualDisplay[] displays = new VirtualDisplay[2];
    private Context base;
    private Object input;
    private Method inject, setDisplay;

    /** 舊版 Shizuku 使用 */
    public EmbedService() {}

    /** 新版 Shizuku 會帶入 Context */
    public EmbedService(Context c) {
        base = c;
    }

    @Override
    protected boolean onTransact(int code, Parcel in, Parcel out, int flags) throws RemoteException {
        if (code == DESTROY) {
            for (VirtualDisplay d : displays) if (d != null) d.release();
            System.exit(0);
        }
        if (code < CREATE || code > START) return super.onTransact(code, in, out, flags);
        // 清掉呼叫者身分，後續都以 shell 身分執行
        long id = Binder.clearCallingIdentity();
        try {
            Object result = handle(code, in);
            if (out != null) {
                out.writeNoException();
                if (result instanceof Integer) out.writeInt((Integer) result);
                else if (result instanceof String) out.writeString((String) result);
            }
        } catch (Throwable e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            if (out != null) {
                out.setDataPosition(0);
                out.writeException(new IllegalStateException(cause.toString()));
            }
        } finally {
            Binder.restoreCallingIdentity(id);
        }
        return true;
    }

    private Object handle(int code, Parcel in) throws Exception {
        switch (code) {
            case CREATE: {
                int slot = in.readInt(), w = in.readInt(), h = in.readInt(), dpi = in.readInt();
                Surface s = Surface.CREATOR.createFromParcel(in);
                if (displays[slot] != null) {
                    displays[slot].resize(w, h, dpi);
                    displays[slot].setSurface(s);
                } else {
                    displays[slot] = create(slot, w, h, dpi, s);
                }
                return displays[slot].getDisplay().getDisplayId();
            }
            case RESIZE: {
                int slot = in.readInt();
                if (displays[slot] != null) displays[slot].resize(in.readInt(), in.readInt(), in.readInt());
                return 0;
            }
            case CLOSE: { // 螢幕消失時，裡面的 App 會一起關閉
                int slot = in.readInt();
                if (displays[slot] != null) displays[slot].release();
                displays[slot] = null;
                return 0;
            }
            case STOP: // 連背景播放一起停止，只有 shell 身分做得到
                new ProcessBuilder("am", "force-stop", in.readString()).start();
                return 0;
            case TOUCH: {
                int slot = in.readInt();
                inject(MotionEvent.CREATOR.createFromParcel(in), slot);
                return 0;
            }
            case KEY: {
                int slot = in.readInt(), key = in.readInt();
                long now = SystemClock.uptimeMillis();
                for (int action : new int[] {KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP}) {
                    inject(new KeyEvent(now, now, action, key, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0,
                            InputDevice.SOURCE_KEYBOARD), slot);
                }
                return 0;
            }
            case MOVE:
                return move(in.readString(), in.readInt()) ? 1 : 0;
            case TOP: {
                int display = in.readInt();
                for (ActivityManager.RunningTaskInfo t : tasks()) {
                    if (displayOf(t) == display) return packageOf(t);
                }
                return "";
            }
            default:
                return start(in.readString(), in.readInt());
        }
    }

    // ---------- 虛擬螢幕 ----------

    /** 系統會核對套件名與身分是否相符，所以要自稱 shell */
    private Context shell() throws Exception {
        if (base == null) {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Object main = at.getMethod("systemMain").invoke(null);
            base = (Context) at.getMethod("getSystemContext").invoke(main);
        }
        return new ContextWrapper(base) {
            @Override
            public String getPackageName() {
                return SHELL;
            }

            @Override
            public String getOpPackageName() {
                return SHELL;
            }

            @Override
            public Context getApplicationContext() {
                return this;
            }
        };
    }

    private VirtualDisplay create(int slot, int w, int h, int dpi, Surface s) throws Exception {
        int flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC
                | DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION
                | DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
                | 1 << 6 // 支援觸控
                | 1 << 8; // 服務結束時關閉裡面的 App，不讓它們跳到主螢幕
        if (android.os.Build.VERSION.SDK_INT >= 33) flags |= 1 << 10 | 1 << 13; // 受信任、不播觸控音
        Constructor<DisplayManager> c = DisplayManager.class.getDeclaredConstructor(Context.class);
        c.setAccessible(true);
        VirtualDisplay d = c.newInstance(shell()).createVirtualDisplay("DualDash" + slot, w, h, dpi, s, flags);
        if (d == null) throw new IllegalStateException("系統拒絕建立虛擬螢幕");
        return d;
    }

    // ---------- 觸控與按鍵 ----------

    private void inject(InputEvent e, int slot) throws Exception {
        if (displays[slot] == null) return;
        if (inject == null) {
            Class<?> k;
            try {
                k = Class.forName("android.hardware.input.InputManagerGlobal"); // Android 14 起
            } catch (ClassNotFoundException old) {
                k = Class.forName("android.hardware.input.InputManager");
            }
            input = k.getMethod("getInstance").invoke(null);
            setDisplay = InputEvent.class.getMethod("setDisplayId", int.class);
            inject = k.getMethod("injectInputEvent", InputEvent.class, int.class);
        }
        setDisplay.invoke(e, displays[slot].getDisplay().getDisplayId());
        inject.invoke(input, e, 0); // 0：不等待處理完成
    }

    // ---------- 視窗 ----------

    private static Object taskManager() throws Exception {
        return Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null);
    }

    /** 由最近使用排到最舊 */
    @SuppressWarnings("unchecked")
    private static List<ActivityManager.RunningTaskInfo> tasks() throws Exception {
        Object tm = taskManager();
        for (Method m : tm.getClass().getMethods()) {
            Class<?>[] p = m.getParameterTypes();
            if (!m.getName().equals("getTasks") || p.length == 0 || p[0] != int.class) continue;
            Object[] a = new Object[p.length];
            a[0] = 100;
            for (int i = 1; i < p.length; i++) a[i] = p[i] == boolean.class ? (Object) false : (Object) (-1);
            return (List<ActivityManager.RunningTaskInfo>) m.invoke(tm, a);
        }
        throw new NoSuchMethodException("getTasks");
    }

    private static int displayOf(ActivityManager.RunningTaskInfo t) throws Exception {
        return Class.forName("android.app.TaskInfo").getField("displayId").getInt(t);
    }

    private static String packageOf(ActivityManager.RunningTaskInfo t) {
        ComponentName c = t.baseActivity != null ? t.baseActivity : t.topActivity;
        return c == null ? "" : c.getPackageName();
    }

    /** 把已開著的 App 搬到另一個螢幕，內容保留；找不到時回傳 false */
    private static boolean move(String pkg, int display) throws Exception {
        for (ActivityManager.RunningTaskInfo t : tasks()) {
            if (!pkg.equals(packageOf(t))) continue;
            if (displayOf(t) == display) return false;
            Object tm = taskManager();
            Method m;
            try {
                m = tm.getClass().getMethod("moveRootTaskToDisplay", int.class, int.class);
            } catch (NoSuchMethodException old) {
                m = tm.getClass().getMethod("moveStackToDisplay", int.class, int.class);
            }
            m.invoke(tm, t.taskId, display);
            return true;
        }
        return false;
    }

    /** 桌面自己開不起來時的備用方式 */
    private static String start(String component, int display) throws Exception {
        java.lang.Process p = new ProcessBuilder("am", "start", "--display", String.valueOf(display),
                "--windowingMode", "1", "-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER",
                "-f", "0x10200000", "-n", component).redirectErrorStream(true).start();
        java.util.Scanner s = new java.util.Scanner(p.getInputStream()).useDelimiter("\\A");
        return s.hasNext() ? s.next().trim() : "";
    }
}
