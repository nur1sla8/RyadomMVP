package com.ryadom.app.util;

import android.content.Context;

import com.ryadom.app.R;
import com.ryadom.app.model.HelpRequest;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/** Дата заявки словами, в часовом поясе телефона. */
public final class When {

    private static final Locale RU = new Locale("ru");

    private When() {
    }

    /** «Сейчас», «Сегодня, 15:30», «Завтра, 09:00», «пт, 18 декабря, 15:30». */
    public static String format(Context ctx, long ms) {
        if (ms <= 0) return ctx.getString(R.string.when_now);
        return day(ctx, ms) + ", " + time(ms);
    }

    /** Время и описание заявки; у срочной время не пишем: «сейчас» через час стало бы неправдой. */
    public static String details(Context ctx, HelpRequest r) {
        if (r.scheduledAt <= 0) return r.description;
        String when = format(ctx, r.scheduledAt);
        return r.description.isEmpty() ? when : when + "\n" + r.description;
    }

    public static String day(Context ctx, long ms) {
        Calendar c = Calendar.getInstance();
        if (sameDay(c, ms)) return ctx.getString(R.string.when_today);
        c.add(Calendar.DAY_OF_YEAR, 1);
        if (sameDay(c, ms)) return ctx.getString(R.string.when_tomorrow);
        return new SimpleDateFormat("EEE, d MMMM", RU).format(new Date(ms));
    }

    public static String time(long ms) {
        return new SimpleDateFormat("HH:mm", RU).format(new Date(ms));
    }

    private static boolean sameDay(Calendar day, long ms) {
        Calendar other = Calendar.getInstance();
        other.setTimeInMillis(ms);
        return day.get(Calendar.YEAR) == other.get(Calendar.YEAR)
                && day.get(Calendar.DAY_OF_YEAR) == other.get(Calendar.DAY_OF_YEAR);
    }
}
