package com.ryadom.app.dispatch;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.ryadom.app.dispatch.CandidateRanker.Candidate;
import com.ryadom.app.eval.EvalFile;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class CandidateRankerTest {

    private static Candidate c(String id, int helped, int same, double metres) {
        return new Candidate(id, id, helped, same, metres, false);
    }

    private static String order(Candidate... list) {
        StringBuilder sb = new StringBuilder();
        for (CandidateRanker.Ranked r : CandidateRanker.rank(Arrays.asList(list))) sb.append(r.candidate.id);
        return sb.toString();
    }

    @Test
    public void experienceLeadsThenCategoryThenDistance() {
        assertEquals("АБ", order(c("Б", 0, 0, 100), c("А", 12, 4, 700)));
        assertEquals("АБ", order(c("Б", 5, 0, 500), c("А", 5, 3, 500)));
        assertEquals("АБ", order(c("Б", 5, 1, 900), c("А", 5, 1, 200)));
    }

    @Test
    public void closeNewcomerBeatsFarSlightlyMoreExperienced() {
        assertEquals("АБ", order(c("Б", 2, 0, 9000), c("А", 0, 0, 100)));
    }

    @Test
    public void withoutExperienceTheNearestIsFirstAndUnknownDistanceIsLast() {
        assertEquals("АБВ", order(c("В", 0, 0, Double.NaN), c("Б", 0, 0, 800), c("А", 0, 0, 90)));
    }

    @Test
    public void busyVolunteerIsAlwaysLast() {
        Candidate busy = new Candidate("Б", "Б", 100, 50, 10, true);
        assertEquals("АБ", order(busy, c("А", 0, 0, Double.NaN)));
    }

    @Test
    public void anyNumberOfPhonesAndStableOrder() {
        assertEquals("", order());
        assertEquals("А", order(c("А", 0, 0, Double.NaN)));
        List<Candidate> many = new ArrayList<>();
        for (int i = 0; i < 20; i++) many.add(c(String.valueOf((char) ('a' + i)), 0, 0, Double.NaN));
        String expected = order(many.toArray(new Candidate[0]));
        Collections.reverse(many);
        assertEquals(expected, order(many.toArray(new Candidate[0])));
    }

    @Test
    public void sameFormulaAsServer() {
        List<String[]> rows = EvalFile.rows("ranking_parity.csv");
        assertTrue(rows.size() >= 5);
        for (String[] r : rows) {
            double metres = r[2].isEmpty() ? Double.NaN : Double.parseDouble(r[2]);
            assertEquals(String.join(";", r), Double.parseDouble(r[3]),
                    CandidateRanker.score(c("А", Integer.parseInt(r[0]), Integer.parseInt(r[1]), metres)).score(), 1e-6);
        }
    }

    @Test
    public void queueSurvivesJson() {
        QueueEntry e = QueueEntry.fromJson(new QueueEntry(
                CandidateRanker.score(c("А", 3, 1, Double.NaN)), QueueEntry.State.RINGING).toJson());
        assertEquals(QueueEntry.State.RINGING, e.state);
        assertEquals(CandidateRanker.score(c("А", 3, 1, Double.NaN)).score(), e.ranked.score(), 1e-9);
    }
}
