package com.ryadom.app.ui.seeker;

import com.ryadom.app.model.HelpRequest.Category;

import org.json.JSONObject;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;

/**
 * Насколько можно верить разбору фразы. Это не вероятность, а оценка по понятным признакам от 0 до 100;
 * общая равна самой слабой части: одна ошибка в заявке уже портит её. Ниже {@link #SURE} экран просит
 * проверить конкретное поле. Отправка в любом случае только после подтверждения человеком.
 *
 *   категория  100 — одна явная; 60 — слова из разных категорий; 30 — не распознана, будет «Другое»
 *   время      100 — названо точно или «срочно»; 70 — додумали половину суток или час («в три», «утром»); 0 — нет
 *   речь       уверенность распознавания, если телефон её сообщает
 *   ИИ         согласен с правилами — 100; дополнил их — 80; спорит — 50
 */
final class VoiceConfidence {

    enum Check { CATEGORY, TIME, SPEECH }

    static final int SURE = 80;
    private static final int AI_ADDED = 80;
    private static final int AI_DISAGREES = 50;

    int category;
    int time;
    int speech = 100;

    int total() {
        return Math.min(speech, Math.min(category, time));
    }

    /** Что человеку стоит перепроверить. */
    Set<Check> checks() {
        Set<Check> result = EnumSet.noneOf(Check.class);
        if (category < SURE) result.add(Check.CATEGORY);
        if (time < SURE) result.add(Check.TIME);
        if (speech < SURE / 2) result.add(Check.SPEECH); // оценки служб речи сильно занижены и несравнимы
        return result;
    }

    /** score из SpeechRecognizer: 0–1, отрицательное — телефон его не сообщает. */
    void heard(float score) {
        if (score > 0) speech = Math.min(100, Math.round(score * 100));
    }

    /** ИИ точнее понимает свободную речь, но чего он не понял, берём из правил. */
    static VoiceRequestParser.Result merge(VoiceRequestParser.Result rules, JSONObject ai, long nowMs, TimeZone zone) {
        VoiceRequestParser.Result r = new VoiceRequestParser.Result();
        r.confidence.speech = rules.confidence.speech;

        Category aiCategory = null;
        for (Category c : Category.values()) {
            if (c.name().equals(ai.optString("category"))) aiCategory = c;
        }
        r.category = aiCategory == null ? rules.category : aiCategory;
        r.confidence.category = aiCategory == null ? rules.confidence.category
                : rules.category == null ? AI_ADDED : rules.category == aiCategory ? 100 : AI_DISAGREES;

        r.description = ai.optString("description").isEmpty() ? rules.description : ai.optString("description");

        long aiWhen = time(ai, nowMs, zone);
        r.when = aiWhen > 0 ? aiWhen : rules.when;
        r.past = aiWhen == 0 && rules.past;
        boolean aiUrgent = ai.optBoolean("urgent");
        r.urgent = r.when == 0 && !r.past && (rules.urgent || aiUrgent);
        if (aiWhen > 0) {
            // Оба додумали одинаково («утром» — 10:00): согласие не делает время названным.
            r.confidence.time = rules.when == 0 && !rules.urgent ? AI_ADDED
                    : Math.abs(rules.when - aiWhen) < 60_000 ? rules.confidence.time : AI_DISAGREES;
        } else if (r.urgent) {
            r.confidence.time = rules.urgent ? rules.confidence.time : AI_DISAGREES;
        } else {
            r.confidence.time = rules.confidence.time;
        }
        return r;
    }

    private static long time(JSONObject ai, long nowMs, TimeZone zone) {
        if (ai.isNull("when")) return 0;
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US);
        format.setTimeZone(zone);
        try {
            Date when = format.parse(ai.optString("when"));
            return when != null && when.getTime() > nowMs ? when.getTime() : 0;
        } catch (ParseException e) {
            return 0; // остаётся время, найденное правилами
        }
    }
}
