package com.ryadom.app.ui;

import android.app.Activity;

import androidx.appcompat.app.AlertDialog;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.ryadom.app.R;
import com.ryadom.app.databinding.DialogStatusBinding;
import com.ryadom.app.databinding.ViewDialogRowBinding;

/** Окно подтверждения: крупный значок, одна мысль, кнопки друг под другом, чтобы не промахнуться. */
public final class StatusDialog {

    private final Activity activity;
    private final DialogStatusBinding b;
    private final AlertDialog dialog;

    private StatusDialog(Activity activity, int title, int message) {
        this.activity = activity;
        b = DialogStatusBinding.inflate(activity.getLayoutInflater());
        b.title.setText(title);
        b.message.setText(message);
        Ui.show(b.btnSecondary, false);
        dialog = new MaterialAlertDialogBuilder(activity).setView(b.getRoot()).create();
    }

    /** Действие, которое трудно вернуть: главная кнопка красная, рядом способ передумать. */
    public static StatusDialog warning(Activity activity, int title, int message) {
        StatusDialog d = new StatusDialog(activity, title, message);
        d.icon(R.drawable.ic_attention, R.color.alert, R.color.alert_soft);
        d.b.btnPrimary.setBackgroundTintList(Ui.csl(activity, R.color.alert));
        return d;
    }

    /** Всё получилось. */
    public static StatusDialog success(Activity activity, int title, int message) {
        StatusDialog d = new StatusDialog(activity, title, message);
        d.icon(R.drawable.ic_check, R.color.ok, R.color.ok_soft);
        return d;
    }

    private void icon(int res, int color, int background) {
        b.icon.setImageResource(res);
        b.icon.setImageTintList(Ui.csl(activity, color));
        b.icon.setBackgroundTintList(Ui.csl(activity, background));
    }

    public StatusDialog row(int label, CharSequence value) {
        ViewDialogRowBinding row = ViewDialogRowBinding.inflate(activity.getLayoutInflater(), b.rows, true);
        row.label.setText(label);
        row.value.setText(value);
        return this;
    }

    public StatusDialog primary(int text, Runnable action) {
        b.btnPrimary.setText(text);
        b.btnPrimary.setOnClickListener(v -> {
            dialog.dismiss();
            action.run();
        });
        return this;
    }

    public StatusDialog secondary(int text) {
        b.btnSecondary.setText(text);
        b.btnSecondary.setOnClickListener(v -> dialog.dismiss());
        Ui.show(b.btnSecondary, true);
        return this;
    }

    /** Сработает и после кнопки, и после «Назад» или касания мимо окна. */
    public StatusDialog onClose(Runnable action) {
        dialog.setOnDismissListener(d -> action.run());
        return this;
    }

    public void show() {
        dialog.show();
    }
}
