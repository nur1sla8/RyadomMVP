package com.ryadom.app.ui.seeker;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.ryadom.app.model.HelpRequest.Category;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import java.util.EnumSet;
import java.util.TimeZone;

public class VoiceConfidenceTest {

    private static final TimeZone ZONE = TimeZone.getTimeZone("UTC");
    private static final long NOW = 1_797_429_600_000L; // 16 декабря 2026, 14:00 UTC

    private static VoiceRequestParser.Result rules(String phrase) {
        return VoiceRequestParser.parse(phrase, NOW, ZONE);
    }

    private static VoiceRequestParser.Result merge(String phrase, String ai) {
        try {
            return VoiceConfidence.merge(rules(phrase), new JSONObject(ai), NOW, ZONE);
        } catch (JSONException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    public void exactPhraseIsTrusted() {
        assertEquals(100, rules("завтра в три часа дня купить хлеб").confidence.total());
        assertEquals(100, rules("завтра в 15:30 купить хлеб").confidence.total());
        assertTrue(rules("завтра в 15:30 купить хлеб").confidence.checks().isEmpty());
    }

    @Test
    public void guessesAreReported() {
        assertEquals(EnumSet.of(VoiceConfidence.Check.TIME), rules("завтра в три купить хлеб").confidence.checks());
        assertEquals(EnumSet.of(VoiceConfidence.Check.TIME), rules("завтра утром купить хлеб").confidence.checks());
        assertEquals(EnumSet.of(VoiceConfidence.Check.CATEGORY),
                rules("завтра в 15:30 купить хлеб и таблетки").confidence.checks());
        assertEquals(30, rules("срочно прочитать письмо").confidence.total());
        assertEquals(0, rules("купить хлеб").confidence.total());
    }

    @Test
    public void badHearingLowersConfidence() {
        VoiceConfidence c = rules("завтра в 15:30 купить хлеб").confidence;
        c.heard(-1);
        assertEquals(100, c.total());
        c.heard(0.3f);
        assertEquals(30, c.total());
        assertEquals(EnumSet.of(VoiceConfidence.Check.SPEECH), c.checks());
    }

    @Test
    public void aiAgreesAddsOrDisagrees() {
        assertEquals(100, merge("завтра в 15:30 купить хлеб",
                "{category:GROCERIES,when:'2026-12-17T15:30',description:'Хлеб',urgent:false}").confidence.total());
        VoiceRequestParser.Result added = merge("завтра в 15:30 починить кран",
                "{category:OTHER,when:'2026-12-17T15:30',description:'',urgent:false}");
        assertEquals(VoiceConfidence.Check.CATEGORY, added.confidence.checks().iterator().next()); // правила: HOUSEHOLD
        VoiceRequestParser.Result disagrees = merge("завтра в 15:30 купить хлеб",
                "{category:GROCERIES,when:'2026-12-17T16:30',description:'',urgent:false}");
        assertEquals(EnumSet.of(VoiceConfidence.Check.TIME), disagrees.confidence.checks());
    }

    @Test
    public void brokenAiAnswerKeepsRules() {
        VoiceRequestParser.Result r = merge("завтра в 15:30 купить хлеб", "{category:null,when:'когда-нибудь'}");
        assertEquals(Category.GROCERIES, r.category);
        assertEquals(rules("завтра в 15:30 купить хлеб").when, r.when);
        assertEquals("Купить хлеб", r.description);
    }
}
