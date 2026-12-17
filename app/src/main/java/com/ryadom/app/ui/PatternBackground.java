package com.ryadom.app.ui;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.ryadom.app.R;

/**
 * Мягкий зелёный паттерн позади всех экранов. Ставится как фон окна при создании каждой Activity;
 * экран может заменить его своим фоном после setContentView (так делает анкета).
 */
public final class PatternBackground implements Application.ActivityLifecycleCallbacks {

    /** 0..255: заметность рисунка. */
    private static final int PATTERN_ALPHA = 20;

    private Bitmap tile;

    private Bitmap tile(Context ctx) {
        if (tile == null) {
            Drawable art = ContextCompat.getDrawable(ctx, R.drawable.art_pattern).mutate();
            int w = art.getIntrinsicWidth(), h = art.getIntrinsicHeight();
            tile = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(tile);
            canvas.drawColor(ContextCompat.getColor(ctx, R.color.bg));
            art.setBounds(0, 0, w, h);
            art.setAlpha(PATTERN_ALPHA);
            art.draw(canvas);
        }
        return tile;
    }

    @Override
    public void onActivityCreated(@NonNull Activity activity, @Nullable Bundle state) {
        BitmapDrawable background = new BitmapDrawable(activity.getResources(), tile(activity));
        background.setTileModeXY(Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
        activity.getWindow().setBackgroundDrawable(background);
    }

    @Override
    public void onActivityStarted(@NonNull Activity a) {
    }

    @Override
    public void onActivityResumed(@NonNull Activity a) {
    }

    @Override
    public void onActivityPaused(@NonNull Activity a) {
    }

    @Override
    public void onActivityStopped(@NonNull Activity a) {
    }

    @Override
    public void onActivitySaveInstanceState(@NonNull Activity a, @NonNull Bundle state) {
    }

    @Override
    public void onActivityDestroyed(@NonNull Activity a) {
    }
}
