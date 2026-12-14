package com.ryadom.app.util;

import android.content.Context;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;

/** Вибрация без падений на устройствах без вибромотора. */
public final class Haptics {

    private Haptics() {
    }

    public static void tick(Context ctx) {
        vibrate(ctx, 25);
    }

    public static void confirm(Context ctx) {
        vibrate(ctx, 120);
    }

    /** Повторяющийся паттерн входящего вызова. */
    public static void ringPattern(Context ctx) {
        Vibrator v = vibrator(ctx);
        if (v == null) return;
        long[] pattern = {0, 600, 800};
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            v.vibrate(VibrationEffect.createWaveform(pattern, 0));
        } else {
            v.vibrate(pattern, 0);
        }
    }

    public static void stop(Context ctx) {
        Vibrator v = vibrator(ctx);
        if (v != null) v.cancel();
    }

    private static void vibrate(Context ctx, long ms) {
        Vibrator v = vibrator(ctx);
        if (v == null) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE));
        } else {
            v.vibrate(ms);
        }
    }

    private static Vibrator vibrator(Context ctx) {
        Vibrator v = (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
        return (v != null && v.hasVibrator()) ? v : null;
    }
}
