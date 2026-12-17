package com.ryadom.app.ui.seeker;

import com.ryadom.app.model.HelpRequest.Category;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

/**
 * Разбирает русскую фразу в заявку по правилам: «Завтра в три часа дня нужно купить хлеб и молоко».
 * Работает без интернета. Ошибиться может, поэтому результат всегда показывается человеку до отправки.
 * Android-классов нет: поведение проверяет VoiceRequestParserTest.
 */
public final class VoiceRequestParser {

    /** Что удалось понять. Незаполненное поле значит «не прозвучало». */
    public static final class Result {
        /** null — непонятно. */
        public Category category;
        /** 0 — время не названо. */
        public long when;
        /** Помощь нужна прямо сейчас. */
        public boolean urgent;
        /** Названо время, которое уже прошло. */
        public boolean past;
        public String description = "";
        final VoiceConfidence confidence = new VoiceConfidence();
    }

    private static final long MINUTE = 60_000L;

    /** Если просят именно сопроводить, остальное — только место: «проводите в аптеку». */
    private static final String[] ESCORT_STRONG = {"сопровод", "сопровож", "проводи", "проводит", "провожа", "провест"};
    private static final String[] PHARMACY = {"аптек", "лекарств", "таблет", "рецепт", "медикамент", "витамин",
            "микстур", "мазь", "бинт", "инсулин", "капли"};
    private static final String[] GROCERIES = {"продукт", "магазин", "супермаркет", "хлеб", "молок", "овощ", "фрукт",
            "еду", "еды", "базар", "рынок", "рынк", "мясо", "яйц", "крупу", "сахар", "яблок", "картош", "кефир"};
    private static final String[] HOUSEHOLD = {"убор", "убрат", "прибрат", "помыт", "посуд", "стирк", "постират",
            "приготов", "лампочк", "почин", "ремонт", "мусор", "дому", "розетк", "полк", "мебел", "окна", "полы",
            "погладит", "подмест"};
    private static final String[] ESCORT = {"погуля", "прогул", "поликлиник", "врач", "больниц", "отвез", "отвест",
            "довез", "довест", "дойти", "доехат", "съезд", "вместе"};

    private static final String[] MONTHS = {"январ", "феврал", "март", "апрел", "ма", "июн", "июл", "август",
            "сентябр", "октябр", "ноябр", "декабр"};
    /** В порядке Calendar: воскресенье — 1. */
    private static final String[][] WEEKDAYS = {{"воскресенье"}, {"понедельник"}, {"вторник"}, {"среду", "среда"},
            {"четверг"}, {"пятницу", "пятница"}, {"субботу", "суббота"}};

    private static final Map<String, Integer> NUMBERS = new HashMap<>();
    private static final Map<String, Integer> ORDINALS = new HashMap<>();

    static {
        put(NUMBERS, 0, "ноль", "один", "два", "три", "четыре", "пять", "шесть", "семь", "восемь", "девять", "десять",
                "одиннадцать", "двенадцать", "тринадцать", "четырнадцать", "пятнадцать", "шестнадцать",
                "семнадцать", "восемнадцать", "девятнадцать", "двадцать");
        NUMBERS.put("одну", 1);
        NUMBERS.put("две", 2);
        // «к девяти», «около пяти», «без двадцати»
        put(NUMBERS, 2, "двух", "трех", "четырех", "пяти", "шести", "семи", "восьми", "девяти", "десяти",
                "одиннадцати", "двенадцати");
        put(NUMBERS, 2, "двум", "трем", "четырем");
        NUMBERS.put("пятнадцати", 15);
        NUMBERS.put("двадцати", 20);
        NUMBERS.put("тридцать", 30);
        NUMBERS.put("сорок", 40);
        NUMBERS.put("пятьдесят", 50);
        put(ORDINALS, 1, "перв", "втор", "треть", "четверт", "пят", "шест", "седьм", "восьм", "девят", "десят",
                "одиннадцат", "двенадцат", "тринадцат", "четырнадцат", "пятнадцат", "шестнадцат", "семнадцат",
                "восемнадцат", "девятнадцат", "двадцат");
        ORDINALS.put("тридцат", 30);
    }

    private static final List<String> FILLERS = Arrays.asList("пожалуйста", "помогите", "помоги", "помочь", "мне",
            "нужно", "нужна", "нужен", "нужны", "надо", "хочу", "здравствуйте", "привет", "алло", "и", "а", "ну",
            "меня", "чтобы", "кто", "нибудь", "можно", "можете", "я", "бы", "хотел", "хотела", "прошу", "помощь");

    private static void put(Map<String, Integer> map, int from, String... words) {
        for (int i = 0; i < words.length; i++) map.put(words[i], from + i);
    }

    private final List<String> original = new ArrayList<>();
    private final List<String> words = new ArrayList<>();
    private boolean[] used;
    private final Calendar now;

    private VoiceRequestParser(String phrase, long nowMs, TimeZone zone) {
        now = Calendar.getInstance(zone);
        now.setTimeInMillis(nowMs);
        for (String raw : phrase.trim().split("\\s+")) {
            String word = strip(raw);
            if (word.isEmpty()) continue;
            original.add(raw);
            words.add(word.toLowerCase(Locale.ROOT).replace('ё', 'е'));
        }
        used = new boolean[words.size()];
    }

    public static Result parse(String phrase, long nowMs, TimeZone zone) {
        VoiceRequestParser p = new VoiceRequestParser(phrase, nowMs, zone);
        Result r = new Result();
        p.findTime(r);
        p.findUrgent(r);
        r.category = p.category();
        r.confidence.category = r.category == null ? 30 : p.mixedCategories ? 60 : 100;
        r.confidence.time = r.urgent ? 100 : r.when == 0 ? 0 : p.guessedTime ? 70 : 100;
        r.description = p.description();
        return r;
    }

    // ---------- Категория ----------

    /** Прозвучали слова из разных категорий, выбрали ту, которых больше. */
    private boolean mixedCategories;

    private Category category() {
        if (count(ESCORT_STRONG) > 0) return Category.ESCORT;
        String[][] stems = {PHARMACY, GROCERIES, HOUSEHOLD, ESCORT};
        Category[] categories = {Category.PHARMACY, Category.GROCERIES, Category.HOUSEHOLD, Category.ESCORT};
        Category best = null;
        int max = 0;
        for (int i = 0; i < stems.length; i++) {
            int n = count(stems[i]);
            mixedCategories |= n > 0 && best != null;
            if (n > max) {
                max = n;
                best = categories[i];
            }
        }
        return best;
    }

    private int count(String[] stems) {
        int n = 0;
        for (String word : words) {
            for (String stem : stems) {
                if (word.startsWith(stem)) {
                    n++;
                    break;
                }
            }
        }
        return n;
    }

    // ---------- Время ----------

    private void findUrgent(Result r) {
        for (int i = 0; i < words.size(); i++) {
            String w = words.get(i);
            boolean says = w.equals("срочно") || w.equals("срочная") || w.equals("сейчас") || w.equals("немедленно");
            // Упавшего человека нельзя просить назвать время. Слова остаются в описании: волонтёру они важны.
            if ((w.equals("упал") || w.equals("упала")) && r.when == 0 && !r.past) r.urgent = true;
            if (!says) continue;
            boolean negated = i > 0 && word(i - 1).equals("не");
            use(i, 1);
            if (negated) use(i - 1, 1);
            else if (r.when == 0 && !r.past) r.urgent = true;
            if (i > 0 && word(i - 1).equals("прямо")) use(i - 1, 1);
        }
    }

    private void findTime(Result r) {
        long relative = relative();
        if (relative > 0) {
            r.when = now.getTimeInMillis() + relative;
            return;
        }
        Calendar day = day();
        boolean today = day != null && sameDay(day, now);
        int minutes = clock();
        if (minutes < 0) return;

        Calendar c = day == null ? (Calendar) now.clone() : day;
        c.set(Calendar.HOUR_OF_DAY, minutes / 60);
        c.set(Calendar.MINUTE, minutes % 60);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        if (!c.after(now)) {
            if (day == null) c.add(Calendar.DAY_OF_YEAR, 1); // «в десять утра», а уже полдень — значит, завтра
            else if (today && guessedHalf && minutes < 12 * 60) c.add(Calendar.HOUR_OF_DAY, 12);
        }
        if (c.after(now)) r.when = c.getTimeInMillis();
        else r.past = true;
    }

    /** «через полчаса», «через 2 часа», «через сорок минут», «через час». */
    private long relative() {
        int i = words.indexOf("через");
        if (i < 0) return 0;
        String next = word(i + 1);
        if (next.equals("полчаса")) {
            use(i, 2);
            return 30 * MINUTE;
        }
        if (next.equals("час")) {
            use(i, 2);
            return 60 * MINUTE;
        }
        if (next.equals("полтора") && word(i + 2).startsWith("час")) {
            use(i, 3);
            return 90 * MINUTE;
        }
        int[] number = number(i + 1);
        if (number == null || number[0] == 0) return 0;
        String unit = word(i + 1 + number[1]);
        long ms = unit.startsWith("час") ? 60 * MINUTE : unit.startsWith("минут") ? MINUTE : 0;
        if (ms > 0) use(i, number[1] + 2);
        return number[0] * ms;
    }

    /** День без времени или null. */
    private Calendar day() {
        Calendar c = (Calendar) now.clone();
        for (int i = 0; i < words.size(); i++) {
            String w = words.get(i);
            int shift = w.equals("сегодня") ? 0 : w.equals("завтра") ? 1 : w.equals("послезавтра") ? 2 : -1;
            if (shift >= 0) {
                use(i, 1);
                c.add(Calendar.DAY_OF_YEAR, shift);
                return c;
            }
            for (int d = 0; d < 7; d++) {
                if (!Arrays.asList(WEEKDAYS[d]).contains(w)) continue;
                use(i, 1);
                if (word(i - 1).equals("в") || word(i - 1).equals("во")) use(i - 1, 1);
                // Сегодня пятница и просят «в пятницу» — это следующая: для сегодня говорят «сегодня».
                int ahead = (d + 1 - now.get(Calendar.DAY_OF_WEEK) + 7) % 7;
                c.add(Calendar.DAY_OF_YEAR, ahead == 0 ? 7 : ahead);
                return c;
            }
            int month = month(w);
            if (month < 0 || i == 0) continue;
            int[] date = dateBefore(i);
            if (date == null || date[0] < 1 || date[0] > 31) continue;
            use(i - date[1], date[1] + 1);
            c.set(Calendar.DAY_OF_MONTH, 1);
            c.set(Calendar.MONTH, month);
            if (date[0] > c.getActualMaximum(Calendar.DAY_OF_MONTH)) return null;
            c.set(Calendar.DAY_OF_MONTH, date[0]);
            if (c.before(now) && !sameDay(c, now)) c.add(Calendar.YEAR, 1);
            return c;
        }
        return null;
    }

    /** Число перед названием месяца: «18», «восемнадцатого», «двадцать первого». {значение, сколько слов}. */
    private int[] dateBefore(int i) {
        String w = word(i - 1);
        if (w.matches("\\d{1,2}")) return new int[]{Integer.parseInt(w), 1};
        if (w.matches("\\d{1,2}-?го")) return new int[]{Integer.parseInt(w.replaceAll("\\D", "")), 1};
        Integer ordinal = !w.endsWith("го") ? null
                : ORDINALS.get(w.equals("третьего") ? "треть" : w.substring(0, w.length() - 3));
        if (ordinal == null) return null;
        String tens = word(i - 2);
        if (ordinal < 10 && (tens.equals("двадцать") || tens.equals("тридцать"))) {
            return new int[]{NUMBERS.get(tens) + ordinal, 2};
        }
        return new int[]{ordinal, 1};
    }

    private static int month(String w) {
        for (int m = 0; m < MONTHS.length; m++) {
            if (m == 4 ? w.equals("мая") : w.startsWith(MONTHS[m]) && w.endsWith("я") || w.equals(MONTHS[m] + "а")) {
                return m;
            }
        }
        return -1;
    }

    /** Половину суток угадали сами: человек не сказал «утра» или «вечера». */
    private boolean guessedHalf;
    /** Время названо не до конца: «в три» без «дня» или просто «утром». */
    private boolean guessedTime;

    /** Время суток в минутах или -1. */
    private int clock() {
        for (int i = 0; i < words.size(); i++) {
            String w = words.get(i);
            if (w.matches("([01]?\\d|2[0-3])[:.\\-]([0-5]\\d)")) {
                String[] p = w.split("[:.\\-]");
                return found(i, 1, Integer.parseInt(p[0]), Integer.parseInt(p[1]));
            }
            int[] before = w.equals("без") ? beforeHour(i) : null;
            if (before != null) return found(i, before[2], before[0], before[1]);
            if (w.startsWith("полтрет")) return found(i, 1, 2, 30);
            if ((w.equals("половине") || w.equals("половина")) && i + 1 < words.size()) {
                String next = word(i + 1);
                Integer hour = !next.endsWith("го") ? null
                        : ORDINALS.get(next.equals("третьего") ? "треть" : next.substring(0, next.length() - 3));
                if (hour != null && hour <= 12) return found(i, 2, hour == 1 ? 12 : hour - 1, 30);
            }
        }
        for (int i = 0; i < words.size(); i++) {
            if (used[i]) continue;
            if (word(i).equals("час") && (i == 0 || word(i - 1).equals("в")
                    || i + 1 < words.size() && word(i + 1).equals("дня"))) {
                return found(i, 1, 1, 0); // «в час дня»
            }
            int[] hour = number(i);
            if (hour == null || hour[0] > 23) continue;
            int next = i + hour[1];
            boolean saysHour = word(next).startsWith("час");
            boolean after = i > 0 && (word(i - 1).equals("в") || word(i - 1).equals("к") || word(i - 1).equals("на"));
            // «два килограмма» — не время: нужен предлог вместе с концом фразы о времени или слово «часа/утра».
            boolean half = half(next + (saysHour ? 1 : 0)) != 0;
            if (!saysHour && !half && !after) continue;
            if (!saysHour && word(i - 1).equals("на") && (!half || word(next).equals("дня"))) continue; // «на 2 дня»
            int length = hour[1] + (saysHour ? 1 : 0);
            int[] minute = number(i + length);
            int min = 0;
            if (minute != null && minute[0] < 60 && (minute[0] >= 10 || minute[1] == 2)) {
                min = minute[0];
                length += minute[1];
                if (word(i + length).startsWith("минут")) length++;
            }
            return found(i, length, hour[0], min);
        }
        String[][] parts = {{"утром"}, {"днем"}, {"вечером"}, {"полдень"}};
        int[] hours = {10, 13, 18, 12};
        for (int p = 0; p < parts.length; p++) {
            int i = words.indexOf(parts[p][0]);
            if (i >= 0) {
                use(i, 1);
                if (word(i - 1).equals("в")) use(i - 1, 1);
                guessedTime = p < 3; // «полдень» — это точное время
                return hours[p] * 60;
            }
        }
        return -1;
    }

    /** «без пятнадцати десять», «без четверти час»: {час, минута, сколько слов} или null. */
    private int[] beforeHour(int i) {
        int[] minutes = word(i + 1).equals("четверти") ? new int[]{15, 1} : number(i + 1);
        if (minutes == null || minutes[0] < 1 || minutes[0] > 30) return null;
        int at = i + 1 + minutes[1];
        if (word(at).startsWith("минут")) at++;
        int[] hour = word(at).equals("час") ? new int[]{1, 1} : number(at);
        if (hour == null || hour[0] < 1 || hour[0] > 23) return null;
        return new int[]{hour[0] == 1 ? 12 : hour[0] - 1, 60 - minutes[0], at + hour[1] - i};
    }

    private int found(int i, int length, int hour, int minute) {
        int from = i;
        int end = i + length;
        int said = hour;
        if (i > 0 && Arrays.asList("в", "к", "на", "около", "часов").contains(word(i - 1))) from--;
        int half = half(end);
        if (half != 0) end++;
        if (half == 0) {
            // «завтра вечером в 8»
            for (int k = 0; k < words.size() && half == 0; k++) {
                half = word(k).equals("утром") ? 1 : word(k).equals("днем") || word(k).equals("вечером") ? 2 : 0;
                if (half != 0) use(k, 1);
            }
        }
        use(from, end - from);
        if (half == 2 && hour < 12) hour += 12;
        else if (half == 1 && hour == 12) hour = 0;
        else if (half == 0 && hour >= 1 && hour <= 7) hour += 12; // «в три» — почти всегда день, а не ночь
        guessedHalf = half == 0;
        guessedTime = half == 0 && said >= 1 && said <= 11;
        return hour * 60 + minute;
    }

    /** 1 — до полудня, 2 — после, 0 — не сказано. */
    private int half(int i) {
        String w = word(i);
        return w.equals("утра") || w.equals("ночи") ? 1 : w.equals("дня") || w.equals("вечера") ? 2 : 0;
    }

    /** Число цифрами или словами: {значение, сколько слов занимает} или null. */
    private int[] number(int i) {
        String w = word(i);
        if (w.matches("\\d{1,2}")) return new int[]{Integer.parseInt(w), 1};
        Integer first = NUMBERS.get(w);
        if (first == null) return null;
        Integer second = first >= 20 ? NUMBERS.get(word(i + 1)) : null;
        return second != null && second > 0 && second < 10 ? new int[]{first + second, 2} : new int[]{first, 1};
    }

    // ---------- Описание ----------

    /** Исходные слова без времени и вступительных «помогите мне, пожалуйста». */
    private String description() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < words.size(); i++) {
            if (used[i] || words.get(i).equals("пожалуйста")) continue;
            if (sb.length() == 0 && FILLERS.contains(words.get(i))) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(original.get(i));
        }
        String text = sb.toString().replaceAll("[\\s,.;:!?]+$", "");
        return text.isEmpty() ? "" : text.substring(0, 1).toUpperCase(new Locale("ru")) + text.substring(1);
    }

    private String word(int i) {
        return i >= 0 && i < words.size() ? words.get(i) : "";
    }

    private void use(int from, int count) {
        for (int i = Math.max(0, from); i < from + count && i < used.length; i++) used[i] = true;
    }

    private static String strip(String raw) {
        int a = 0;
        int b = raw.length();
        while (a < b && !Character.isLetterOrDigit(raw.charAt(a))) a++;
        while (b > a && !Character.isLetterOrDigit(raw.charAt(b - 1))) b--;
        return raw.substring(a, b);
    }

    private static boolean sameDay(Calendar a, Calendar b) {
        return a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR);
    }
}
