package com.ryadom.app.ui;

import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.provider.Settings;
import android.view.View;

import androidx.core.content.ContextCompat;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Мелкие UI-помощники, общие для экранов. */
final class Ui {

    private Ui() {
    }

    static void tintDot(View dot, int colorRes) {
        Drawable d = dot.getBackground().mutate();
        if (d instanceof GradientDrawable) {
            ((GradientDrawable) d).setColor(ContextCompat.getColor(dot.getContext(), colorRes));
        }
    }

    static ColorStateList csl(Context ctx, int colorRes) {
        return ColorStateList.valueOf(ContextCompat.getColor(ctx, colorRes));
    }

    static String now() {
        return new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date());
    }

    static void openAppSettings(Context ctx) {
        Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", ctx.getPackageName(), null));
        ctx.startActivity(i);
    }
}
