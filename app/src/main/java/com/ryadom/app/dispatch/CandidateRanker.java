package com.ryadom.app.dispatch;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Решает, в каком порядке звонить волонтёрам. Каждый получает от 0 до 100 баллов:
 *
 *   опыт      до 50   50 · n / (n + 5), n — сколько заявок выполнил и подтвердил кодом
 *   близость  до 30   30 / (1 + расстояние в км)
 *   категория до 20   20 · k / (k + 2), k — сколько из них были той же категории
 *
 * Опыт важнее всего, но растёт с насыщением: между 0 и 5 заявками разница велика, между 50 и 55 почти нет.
 * Тот, кто уже едет к другому человеку, идёт после всех свободных. Неизвестное расстояние даёт 0 баллов.
 * Веса выбраны вручную, а не обучены: настоящих данных о вызовах пока нет.
 *
 * Та же формула на сервере — backend/ranking.py; совпадение проверяет общий файл ranking_parity.csv.
 * Android-классов нет, поэтому всё проверяется обычными тестами.
 */
public final class CandidateRanker {

    public static final double MAX_EXPERIENCE = 50;
    public static final double MAX_DISTANCE = 30;
    public static final double MAX_CATEGORY = 20;
    private static final double EXPERIENCE_HALF = 5;
    private static final double CATEGORY_HALF = 2;

    private CandidateRanker() {
    }

    /** Что известно о волонтёре в момент вызова. */
    public static final class Candidate {
        public final String id;
        public final String name;
        public final int helped;
        public final int helpedInCategory;
        /** NaN — неизвестно или координаты тестовые. */
        public final double distanceM;
        /** Уже помогает по другому срочному вызову. */
        public final boolean busy;

        public Candidate(String id, String name, int helped, int helpedInCategory, double distanceM, boolean busy) {
            this.id = id;
            this.name = name;
            this.helped = helped;
            this.helpedInCategory = helpedInCategory;
            this.distanceM = distanceM;
            this.busy = busy;
        }
    }

    /** Кандидат с баллами по частям, чтобы порядок можно было объяснить. */
    public static final class Ranked {
        public final Candidate candidate;
        public final double experience;
        public final double distance;
        public final double category;

        private Ranked(Candidate c) {
            candidate = c;
            experience = MAX_EXPERIENCE * c.helped / (c.helped + EXPERIENCE_HALF);
            distance = Double.isNaN(c.distanceM) ? 0 : MAX_DISTANCE / (1 + c.distanceM / 1000);
            category = MAX_CATEGORY * c.helpedInCategory / (c.helpedInCategory + CATEGORY_HALF);
        }

        public double score() {
            return experience + distance + category;
        }
    }

    public static Ranked score(Candidate c) {
        return new Ranked(c);
    }

    /** Лучший — первый. При равных баллах ближе, затем по id: порядок не должен прыгать между обновлениями. */
    public static List<Ranked> rank(List<Candidate> candidates) {
        List<Ranked> result = new ArrayList<>();
        for (Candidate c : candidates) result.add(score(c));
        result.sort(Comparator.<Ranked, Boolean>comparing(r -> r.candidate.busy)
                .thenComparing(Comparator.comparingDouble(Ranked::score).reversed())
                .thenComparingDouble(r -> r.candidate.distanceM) // NaN сортируется последним
                .thenComparing(r -> r.candidate.id));
        return result;
    }
}
