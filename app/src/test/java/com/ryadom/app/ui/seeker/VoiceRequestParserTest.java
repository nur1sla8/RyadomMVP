package com.ryadom.app.ui.seeker;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.ryadom.app.model.HelpRequest.Category;

import org.junit.Test;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

public class VoiceRequestParserTest {

    private static final TimeZone ZONE = TimeZone.getTimeZone("Asia/Almaty");

    /** «Сейчас» — среда, 16 декабря 2026, 14:00. */
    private static VoiceRequestParser.Result parse(String phrase) {
        try {
            return VoiceRequestParser.parse(phrase, format().parse("2026-12-16 14:00").getTime(), ZONE);
        } catch (java.text.ParseException e) {
            throw new AssertionError(e);
        }
    }

    private static SimpleDateFormat format() {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US);
        f.setTimeZone(ZONE);
        return f;
    }

    private static void assertWhen(String expected, String phrase) {
        assertEquals(phrase, expected, format().format(new Date(parse(phrase).when)));
    }

    private static void assertCategory(Category expected, String phrase) {
        assertEquals(phrase, expected, parse(phrase).category);
    }

    @Test
    public void fullPhrase() {
        VoiceRequestParser.Result r = parse("Пожалуйста, завтра в 15:30 мне нужно купить хлеб и молоко");
        assertEquals(Category.GROCERIES, r.category);
        assertEquals("2026-12-17 15:30", format().format(new Date(r.when)));
        assertEquals("Купить хлеб и молоко", r.description);
        assertFalse(r.urgent);
    }

    @Test
    public void times() {
        assertWhen("2026-12-17 15:00", "завтра в три часа дня");
        assertWhen("2026-12-17 15:00", "завтра в 3");
        assertWhen("2026-12-17 09:00", "завтра в девять утра");
        assertWhen("2026-12-17 20:00", "завтра вечером в 8");
        assertWhen("2026-12-18 14:30", "послезавтра в половине третьего");
        assertWhen("2026-12-17 14:30", "завтра полтретьего");
        assertWhen("2026-12-17 13:00", "завтра в час дня");
        assertWhen("2026-12-17 15:20", "завтра в пятнадцать двадцать");
        assertWhen("2026-12-16 18:00", "сегодня вечером в аптеку");
        assertWhen("2026-12-16 21:00", "сегодня в 9");
        assertWhen("2026-12-17 09:45", "завтра без пятнадцати десять утра");
        assertWhen("2026-12-17 12:50", "завтра без десяти час дня");
        assertWhen("2026-12-17 17:45", "завтра без четверти шесть вечера");
        assertWhen("2026-12-17 14:35", "завтра без двадцати пяти минут три дня");
        assertWhen("2026-12-17 09:00", "завтра к девяти утра в больницу");
        assertEquals(0, parse("купить печенье без сахара").when);
        assertWhen("2026-12-16 14:30", "через полчаса");
        assertWhen("2026-12-16 16:00", "через два часа");
        assertWhen("2026-12-16 14:45", "через сорок пять минут");
    }

    @Test
    public void dates() {
        assertWhen("2026-12-18 10:00", "в пятницу в 10 утра");
        assertWhen("2026-12-23 10:00", "в среду в 10 утра");
        assertWhen("2026-12-20 12:00", "20 декабря в 12");
        assertWhen("2026-12-21 12:00", "двадцать первого декабря в 12");
        assertWhen("2027-01-03 11:00", "третьего января в 11 часов");
    }

    @Test
    public void timeWithoutDayIsNextOccurrence() {
        assertWhen("2026-12-16 18:00", "в 18:00");
        assertWhen("2026-12-17 10:00", "в десять утра");
    }

    @Test
    public void pastAndMissingTimeAreNotInvented() {
        VoiceRequestParser.Result past = parse("сегодня в 9 утра в аптеку");
        assertEquals(0, past.when);
        assertTrue(past.past);
        assertEquals(0, parse("завтра нужно в аптеку").when);
        assertEquals(0, parse("купить два килограмма картошки").when);
        assertEquals(0, parse("купить на 2 дня хлеба").when);
        assertEquals(0, parse("30 февраля сходить в магазин").when);
    }

    @Test
    public void categories() {
        assertCategory(Category.PHARMACY, "забрать таблетки по рецепту");
        assertCategory(Category.PHARMACY, "купить лекарства");
        assertCategory(Category.HOUSEHOLD, "помочь по дому, помыть посуду");
        assertCategory(Category.ESCORT, "проводите меня в аптеку");
        assertCategory(Category.ESCORT, "дойти до поликлиники");
        assertNull(parse("прочитать письмо").category);
    }

    @Test
    public void urgency() {
        assertTrue(parse("Срочно нужна помощь").urgent);
        assertTrue(parse("прямо сейчас помогите дойти до врача").urgent);
        assertTrue(parse("я упала не могу встать").urgent);
        assertEquals("Упала не могу встать", parse("я упала не могу встать").description);
        assertFalse(parse("не срочно, купить хлеб").urgent);
        assertFalse(parse("срочно завтра в 10 утра").urgent);
        assertEquals("", parse("Срочно нужна помощь").description);
    }

    @Test
    public void emptyPhrase() {
        VoiceRequestParser.Result r = parse("  ");
        assertEquals("", r.description);
        assertNull(r.category);
        assertEquals(0, r.when);
    }
}
