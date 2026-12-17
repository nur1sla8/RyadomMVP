package com.ryadom.app.ui;

import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;

import androidx.core.content.ContextCompat;

import com.ryadom.app.R;

/** Полупрозрачная иллюстрация на весь экран поверх цвета фона, с обрезкой как у centerCrop. */
public final class ArtBackground extends Drawable {

    /** 0..255: чем больше, тем заметнее картинка и хуже читается текст на ней. */
    private static final int ART_ALPHA = 70;

    private final Drawable art;
    private final int base;

    private ArtBackground(Activity activity) {
        art = ContextCompat.getDrawable(activity, R.drawable.art_ala_too_full).mutate();
        art.setAlpha(ART_ALPHA);
        base = ContextCompat.getColor(activity, R.color.bg);
    }

    public static void apply(Activity activity) {
        activity.getWindow().setBackgroundDrawable(new ArtBackground(activity));
    }

    @Override
    public void draw(Canvas canvas) {
        Rect b = getBounds();
        canvas.drawColor(base);
        float w = art.getIntrinsicWidth(), h = art.getIntrinsicHeight();
        float scale = Math.max(b.width() / w, b.height() / h);
        int dw = (int) Math.ceil(w * scale), dh = (int) Math.ceil(h * scale);
        int left = b.left + (b.width() - dw) / 2, top = b.top + (b.height() - dh) / 2;
        art.setBounds(left, top, left + dw, top + dh);
        art.draw(canvas);
    }

    @Override
    public void setAlpha(int alpha) {
    }

    @Override
    public void setColorFilter(ColorFilter filter) {
    }

    @Override
    public int getOpacity() {
        return PixelFormat.OPAQUE;
    }
}
