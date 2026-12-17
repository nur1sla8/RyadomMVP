package com.ryadom.app.ui.seeker;

import com.ryadom.app.dispatch.CandidateRanker;
import com.ryadom.app.dispatch.CandidateRanker.Candidate;
import com.ryadom.app.eval.EvalFile;
import com.ryadom.app.model.HelpRequest.Category;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

/**
 * Не проверяет, а измеряет: сравнивает разбор фраз и порядок волонтёров с ответами людей и пишет отчёт
 * в build/reports/quality.md. Плохой результат тест не роняет: его нужно увидеть, а не спрятать.
 * Запуск: sh docs/eval/measure.sh
 */
public class QualityReportTest {

    private static final TimeZone ZONE = TimeZone.getTimeZone("Asia/Bishkek");
    private final StringBuilder out = new StringBuilder("# Замер качества\n");

    @Test
    public void writeReport() throws IOException, ParseException {
        voice("Фразы разработчика", "voice_phrases.csv");
        voice("Фразы команды", "voice_phrases_team.csv");
        ranking();
        File file = new File("build/reports/quality.md");
        file.getParentFile().mkdirs();
        Files.write(file.toPath(), out.toString().getBytes(StandardCharsets.UTF_8));
    }

    private void voice(String title, String name) throws ParseException {
        line("\n## Голос: " + title);
        List<String[]> rows = EvalFile.rows(name);
        if (rows.isEmpty()) {
            line("Фраз пока нет: добавьте их в app/src/test/resources/eval/" + name);
            return;
        }
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US);
        format.setTimeZone(ZONE);
        long now = format.parse("2026-12-16 14:00").getTime();
        int category = 0, time = 0, urgent = 0, all = 0, sure = 0, sureRight = 0;
        List<String> errors = new ArrayList<>();
        for (String[] row : rows) {
            if (row.length != 4) throw new AssertionError("Нужно 4 столбца: " + String.join(";", row));
            VoiceRequestParser.Result r = VoiceRequestParser.parse(row[0], now, ZONE);
            Category expected = Category.valueOf(row[1]);
            long when = row[2].equals("-") ? 0 : format.parse(row[2]).getTime();
            Category actual = r.category == null ? Category.OTHER : r.category;
            boolean c = actual == expected;
            boolean t = r.when == when;
            boolean u = r.urgent == row[3].equals("да");
            if (c) category++;
            if (t) time++;
            if (u) urgent++;
            if (c && t && u) all++;
            boolean confident = r.confidence.total() >= VoiceConfidence.SURE;
            if (confident) sure++;
            if (confident && c && t && u) sureRight++;
            if (!c || !t || !u) {
                errors.add("- «" + row[0] + "»: " + (c ? "" : "категория " + actual + " вместо " + expected + "; ")
                        + (t ? "" : "время " + (r.when == 0 ? "не найдено" : format.format(r.when)) + " вместо " + row[2] + "; ")
                        + (u ? "" : "срочность " + (r.urgent ? "да" : "нет") + " вместо " + row[3] + "; ")
                        + "уверенность " + r.confidence.total());
            }
        }
        int n = rows.size();
        line("| Что верно | Результат |\n|---|---|");
        line("| Категория | " + share(category, n) + " |");
        line("| Дата и время | " + share(time, n) + " |");
        line("| Срочность | " + share(urgent, n) + " |");
        line("| Заявка целиком | " + share(all, n) + " |");
        line("| Разбор уверен (" + VoiceConfidence.SURE + "+) | " + share(sure, n) + " |");
        line("| Из уверенных верны целиком | " + share(sureRight, sure) + " |");
        line("\nОшибки: " + errors.size());
        for (String e : errors) line(e);
    }

    private void ranking() {
        line("\n## Порядок волонтёров");
        Map<String, List<String[]>> cases = new LinkedHashMap<>();
        for (String[] row : EvalFile.rows("ranking_cases.csv")) {
            if (row.length != 6) throw new AssertionError("Нужно 6 столбцов: " + String.join(";", row));
            cases.computeIfAbsent(row[0], k -> new ArrayList<>()).add(row);
        }
        int labelled = 0, ours = 0, nearest = 0, mostTasks = 0;
        double random = 0;
        List<String> misses = new ArrayList<>();
        for (Map.Entry<String, List<String[]>> e : cases.entrySet()) {
            List<Candidate> list = new ArrayList<>();
            String best = null;
            for (String[] r : e.getValue()) {
                list.add(new Candidate(r[1], r[1], Integer.parseInt(r[2]), Integer.parseInt(r[3]),
                        r[4].isEmpty() ? Double.NaN : Double.parseDouble(r[4]), false));
                if (!r[5].equals("да")) continue;
                if (best != null) throw new AssertionError("Сценарий " + e.getKey() + ": лучших должно быть ровно один");
                best = r[1];
            }
            if (best == null) continue;
            labelled++;
            random += 1.0 / list.size();
            String first = CandidateRanker.rank(list).get(0).candidate.id;
            if (first.equals(best)) ours++;
            else misses.add("- сценарий " + e.getKey() + ": диспетчер выбрал " + first + ", люди — " + best);
            if (list.stream().min(Comparator.comparingDouble(c -> c.distanceM)).get().id.equals(best)) nearest++;
            if (list.stream().max(Comparator.comparingInt(c -> c.helped)).get().id.equals(best)) mostTasks++;
        }
        if (labelled == 0) {
            line("Сценариев: " + cases.size() + ", размечено людьми: 0. Метрики нет, пока команда не заполнит "
                    + "последний столбец в app/src/test/resources/eval/ranking_cases.csv");
            return;
        }
        line("Размечено сценариев: " + labelled + " из " + cases.size() + "\n");
        line("| Кто выбирает первого | Совпало с людьми |\n|---|---|");
        line("| Наш диспетчер | " + share(ours, labelled) + " |");
        line("| Только ближайший | " + share(nearest, labelled) + " |");
        line("| Только по числу заявок | " + share(mostTasks, labelled) + " |");
        line(String.format(Locale.ROOT, "| Случайный (в среднем) | %.1f из %d |", random, labelled));
        for (String m : misses) line(m);
    }

    private static String share(int part, int total) {
        return total == 0 ? "нет данных" : part + " из " + total + " (" + Math.round(100.0 * part / total) + "%)";
    }

    private void line(String s) {
        out.append(s).append('\n');
    }
}
