package tw.dualdash.launcher;

import android.content.Context;
import android.media.audiofx.AudioEffect;
import android.media.audiofx.DynamicsProcessing;
import android.media.audiofx.Equalizer;

/**
 * 自製等化器。套在 Android 的總輸出（session 0），所以 Spotify、YouTube 等都會經過；
 * 收音機等不經過 Android 的聲音不受影響。桌面程式活著時才有效，桌面啟動時會重新套用。
 */
final class Eq {
    static final int[] FREQ = {31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000};
    static final int MAX_DB = 10;
    static final String[] NAMES = {"EDM", "鄉村搖滾", "抒情搖滾", "抒情歌", "自訂"};
    /** 各風格的預設值（dB），依上面十個頻率 */
    private static final float[][] PRESET = {
            {4, 5, 3.5f, 0.5f, -1.5f, -1, 0.5f, 2, 3, 3}, // 低音有力、中低音收乾淨、高音明亮
            {1, 2.5f, 2.5f, 0.5f, -0.5f, 0.5f, 2, 2.5f, 2, 1.5f}, // 吉他與鼓的顆粒感
            {1.5f, 3, 2.5f, 0, -0.5f, 1, 2, 1.5f, 1.5f, 1.5f}, // 厚度加上主唱靠前
            {0.5f, 1.5f, 1.5f, 0.5f, 0, 1.5f, 2.5f, 1.5f, 1, 1}, // 人聲清楚、低音柔和
            {0, 0, 0, 0, 0, 0, 0, 0, 0, 0}};
    /** 實際送出的段數；把十段連成平滑曲線，段與段之間才不會有落差 */
    private static final int FINE = 40;

    /** 給設定頁顯示 */
    static volatile String status = "關閉";

    private static DynamicsProcessing modern;
    private static Equalizer simple;

    private Eq() {}

    static boolean on(Store s) {
        return s.getInt("eqOn") == 1;
    }

    static int preset(Store s) {
        return s.getInt("eqPreset") % NAMES.length;
    }

    /** 目前風格的十段數值；使用者調過的優先 */
    static float[] gains(Store s) {
        int i = preset(s);
        return parse(s.get("eq:" + i), PRESET[i]);
    }

    static float[] parse(String saved, float[] fallback) {
        String[] part = saved == null ? new String[0] : saved.split(",");
        if (part.length != FREQ.length) return fallback.clone();
        float[] out = new float[FREQ.length];
        try {
            for (int i = 0; i < out.length; i++) out[i] = limit(Float.parseFloat(part[i]));
        } catch (NumberFormatException e) {
            return fallback.clone();
        }
        return out;
    }

    static void save(Store s, float[] gains) {
        StringBuilder b = new StringBuilder();
        for (float g : gains) b.append(b.length() == 0 ? "" : ",").append(g);
        s.set("eq:" + preset(s), b.toString());
    }

    static void reset(Store s) {
        s.set("eq:" + preset(s), null);
    }

    static float limit(float db) {
        return Math.max(-MAX_DB, Math.min(MAX_DB, db));
    }

    /** 任一頻率的增益：在相鄰兩段之間平滑過渡 */
    static float at(float[] gains, double hz) {
        double x = Math.log(hz / FREQ[0]) / Math.log(2);
        if (x <= 0) return gains[0];
        int i = (int) x;
        if (i >= gains.length - 1) return gains[gains.length - 1];
        double t = x - i;
        t = t * t * (3 - 2 * t);
        return (float) (gains[i] + (gains[i + 1] - gains[i]) * t);
    }

    /** 第 i 個細分段的上緣頻率，20 Hz 到 20 kHz 等比例排列 */
    static double edge(int i) {
        return 20 * Math.pow(1000, (i + 1) / (double) FINE);
    }

    /** 先把整體降一些，再由限幅器接住峰值，才不會破音 */
    static float headroom(float[] gains) {
        float top = 0;
        for (float g : gains) top = Math.max(top, g);
        return -0.6f * top;
    }

    static void apply(Context c) {
        Store s = new Store(c);
        if (!on(s)) {
            release();
            status = "關閉";
            return;
        }
        float[] gains = gains(s);
        try {
            if (simple == null) {
                modern(gains);
                status = "使用中（" + NAMES[preset(s)] + "）";
                return;
            }
        } catch (RuntimeException e) { // 這台車機沒有這個音效引擎
            release();
        }
        try {
            simple(gains);
            status = "使用中（" + NAMES[preset(s)] + "，簡易引擎）";
        } catch (RuntimeException e) {
            release();
            status = "無法啟用：" + e.getMessage();
        }
    }

    /** 系統音訊服務重啟，或控制權被別的音效 App 拿走時，重新建立 */
    static void check(Context c) {
        AudioEffect e = modern != null ? modern : simple;
        try {
            if (e != null && e.hasControl() && e.getEnabled()) return;
        } catch (RuntimeException dead) {
            // 重新建立
        }
        release();
        apply(c);
    }

    private static void release() {
        if (modern != null) modern.release();
        if (simple != null) simple.release();
        modern = null;
        simple = null;
    }

    private static void enable(AudioEffect e) {
        if (e.setEnabled(true) != AudioEffect.SUCCESS) throw new IllegalStateException("系統拒絕啟用");
    }

    private static void modern(float[] gains) {
        boolean fresh = modern == null;
        if (fresh) {
            // 預設的分析長度太短，低音各段會分不開，調了也沒有變化，所以要 40 毫秒
            modern = new DynamicsProcessing(1, 0, new DynamicsProcessing.Config.Builder(
                    DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2,
                    true, FINE, false, 0, false, 0, true).setPreferredFrameDuration(40).build());
            modern.setLimiterAllChannelsTo(new DynamicsProcessing.Limiter(true, true, 0, 1, 60, 10, -1, 0));
        }
        modern.setInputGainAllChannelsTo(headroom(gains));
        DynamicsProcessing.Eq eq = new DynamicsProcessing.Eq(true, true, FINE);
        for (int i = 0; i < FINE; i++) {
            double middle = edge(i) / Math.pow(1000, 0.5 / FINE);
            eq.setBand(i, new DynamicsProcessing.EqBand(true, (float) edge(i), at(gains, middle)));
        }
        modern.setPreEqAllChannelsTo(eq);
        if (fresh) enable(modern);
    }

    private static void simple(float[] gains) {
        boolean fresh = simple == null;
        if (fresh) simple = new Equalizer(1, 0);
        short[] range = simple.getBandLevelRange();
        float down = headroom(gains);
        for (short b = 0; b < simple.getNumberOfBands(); b++) {
            float db = at(gains, simple.getCenterFreq(b) / 1000.0) + down;
            simple.setBandLevel(b, (short) Math.max(range[0], Math.min(range[1], Math.round(db * 100))));
        }
        if (fresh) enable(simple);
    }
}
