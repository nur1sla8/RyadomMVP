package com.ryadom.app.util;

import android.content.Context;

import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.os.LocaleListCompat;

import java.util.Locale;

/** Язык интерфейса. Выбор хранит AppCompat (на Android 13+ — система), своих настроек нет. */
public final class Lang {

    public static final String RU = "ru";
    public static final String KY = "ky";

    private Lang() {
    }

    public static boolean isKy() {
        LocaleListCompat chosen = AppCompatDelegate.getApplicationLocales();
        Locale locale = chosen.isEmpty() ? Locale.getDefault() : chosen.get(0);
        return locale != null && KY.equals(locale.getLanguage());
    }

    /** Локаль для дат и чисел. Для любого языка, кроме кыргызского, интерфейс русский. */
    public static Locale locale() {
        return new Locale(isKy() ? KY : RU);
    }

    /** Короткие тексты из кода, где нет Context с ресурсами. */
    public static String t(String ru, String ky) {
        return isKy() ? ky : ru;
    }

    /** Активити пересоздадутся сами. */
    public static void set(String tag) {
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tag));
    }

    public static void showPicker(Context ctx) {
        String[] tags = {RU, KY};
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(ctx)
                .setTitle(com.ryadom.app.R.string.language_title)
                .setSingleChoiceItems(new String[]{"Русский", "Кыргызча"}, isKy() ? 1 : 0, (dialog, which) -> {
                    dialog.dismiss();
                    if (which != (isKy() ? 1 : 0)) set(tags[which]);
                })
                .show();
    }
}
