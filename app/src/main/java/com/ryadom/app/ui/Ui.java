package com.ryadom.app.ui;

import android.Manifest;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.ContextCompat;

import com.ryadom.app.R;
import com.ryadom.app.data.RepoError;
import com.ryadom.app.model.HelpRequest;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Мелкие UI-помощники, общие для экранов. */
public final class Ui {

    private Ui() {
    }

    public static void tintDot(View dot, int colorRes) {
        Drawable d = dot.getBackground().mutate();
        if (d instanceof GradientDrawable) {
            ((GradientDrawable) d).setColor(ContextCompat.getColor(dot.getContext(), colorRes));
        }
    }

    public static ColorStateList csl(Context ctx, int colorRes) {
        return ColorStateList.valueOf(ContextCompat.getColor(ctx, colorRes));
    }

    public static String now() {
        return new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date());
    }

    public static void openAppSettings(Context ctx) {
        Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", ctx.getPackageName(), null));
        ctx.startActivity(i);
    }

    /** Открывает набор номера; звонит человек сам. */
    public static void dial(Context ctx, String phone) {
        try {
            ctx.startActivity(new Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", phone, null)));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(ctx, ctx.getString(R.string.dial_no_app, phone), Toast.LENGTH_LONG).show();
        }
    }

    /** Экран обновляется раз в секунду: без проверки TalkBack перечитывал бы один и тот же текст. */
    public static void setText(TextView view, CharSequence text) {
        if (!TextUtils.equals(view.getText(), text)) view.setText(text);
    }

    public static void show(View view, boolean visible) {
        view.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    public static boolean hasMic(Context ctx) {
        return ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED;
    }

    public static int errorText(RepoError error) {
        switch (error) {
            case NETWORK:
                return R.string.err_network;
            case ALREADY_TAKEN:
                return R.string.err_already_taken;
            case WRONG_CODE:
                return R.string.err_wrong_code;
            case CODE_LOCKED:
                return R.string.err_code_locked;
            case WRONG_STATUS:
            case NOT_FOUND:
                return R.string.err_wrong_status;
            case BAD_TIME:
                return R.string.err_bad_time;
            default:
                return R.string.err_action;
        }
    }

    /** Заголовок заявки: у срочного вызова категорию часто не спрашивали. */
    public static int titleOf(HelpRequest r) {
        return r.type == HelpRequest.Type.URGENT && r.category == HelpRequest.Category.OTHER
                ? R.string.urgent_label : categoryLabel(r.category);
    }

    /** Первая буква имени для круга вместо фотографии. */
    public static String initial(String name) {
        String n = name == null ? "" : name.trim();
        return n.isEmpty() ? "?" : n.substring(0, n.offsetByCodePoints(0, 1)).toUpperCase(Locale.ROOT);
    }

    public static int iconOf(HelpRequest r) {
        if (r.type == HelpRequest.Type.URGENT && r.category == HelpRequest.Category.OTHER) return R.drawable.ic_phone;
        switch (r.category) {
            case GROCERIES:
                return R.drawable.ic_groceries;
            case PHARMACY:
                return R.drawable.ic_pharmacy;
            case HOUSEHOLD:
                return R.drawable.ic_household;
            case ESCORT:
                return R.drawable.ic_escort;
            default:
                return R.drawable.ic_other;
        }
    }

    /** Название категории для экрана. */
    public static int categoryLabel(HelpRequest.Category category) {
        switch (category) {
            case GROCERIES:
                return R.string.cat_groceries;
            case PHARMACY:
                return R.string.cat_pharmacy;
            case HOUSEHOLD:
                return R.string.cat_household;
            case ESCORT:
                return R.string.cat_escort;
            default:
                return R.string.cat_other;
        }
    }
}
