package com.ryadom.app.ui.seeker;

import android.content.Context;
import android.util.AttributeSet;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

import com.ryadom.app.R;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Locale;
import java.util.function.LongConsumer;

/** Один месяц сеткой. Дни вне разрешённого промежутка видны, но не нажимаются. */
public class MonthView extends LinearLayout {


    private static final int DAYS = 7;

    private LongConsumer onPick = day -> {
    };

    public MonthView(Context context, AttributeSet attrs) {
        super(context, attrs);
        setOrientation(VERTICAL);
    }

    void setOnPick(LongConsumer listener) {
        onPick = listener;
    }

    /** Все значения — полночь дня в миллисекундах; selected = 0, если день не выбран. */
    void show(long month, long selected, long min, long max) {
        removeAllViews();
        Calendar day = Calendar.getInstance();
        day.setTimeInMillis(month);
        day.set(Calendar.DAY_OF_MONTH, 1);
        int current = day.get(Calendar.MONTH);
        // Неделя начинается с понедельника независимо от языка телефона.
        int shift = (day.get(Calendar.DAY_OF_WEEK) + 5) % DAYS;

        LinearLayout names = week();
        for (String name : getResources().getStringArray(R.array.week_days)) {
            TextView head = cell(names, 16);
            head.setText(name);
            head.setTextColor(ContextCompat.getColor(getContext(), R.color.text_secondary));
            head.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        SimpleDateFormat spoken = new SimpleDateFormat("EEEE, d MMMM", com.ryadom.app.util.Lang.locale());
        LinearLayout week = week();
        for (int i = 0; i < shift; i++) cell(week, 18);
        int column = shift;
        while (day.get(Calendar.MONTH) == current) {
            if (column == DAYS) {
                week = week();
                column = 0;
            }
            long at = day.getTimeInMillis();
            TextView v = cell(week, 18);
            v.setText(String.valueOf(day.get(Calendar.DAY_OF_MONTH)));
            v.setContentDescription(spoken.format(day.getTime()));
            v.setTextColor(ContextCompat.getColorStateList(getContext(), R.color.day_text));
            v.setBackgroundResource(R.drawable.bg_day);
            v.setSelected(at == selected);
            v.setEnabled(at >= min && at <= max);
            if (v.isEnabled()) v.setOnClickListener(x -> onPick.accept(at));
            day.add(Calendar.DAY_OF_MONTH, 1);
            column++;
        }
        for (; column < DAYS; column++) cell(week, 18);
    }

    private LinearLayout week() {
        LinearLayout row = new LinearLayout(getContext());
        row.setBaselineAligned(false); // иначе у Nunito ячейки съезжают и становятся ниже 48dp
        addView(row, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        return row;
    }

    private TextView cell(LinearLayout row, int textSp) {
        TextView v = new TextView(getContext());
        v.setGravity(Gravity.CENTER);
        v.setTextSize(textSp);
        row.addView(v, new LayoutParams(0, Math.round(49 * getResources().getDisplayMetrics().density), 1));
        return v;
    }
}
