package com.ryadom.app;

/** Все настраиваемые константы MVP в одном месте. */
public final class Config {

    private Config() {
    }

    /** TCP-порт, на котором волонтёр принимает вызовы. */
    public static final int TCP_PORT = 47800;
    /** UDP-порт, на котором волонтёр отвечает на поиск. */
    public static final int DISCOVERY_PORT = 47801;

    /** Сколько ждём ответов на широковещательный поиск. */
    public static final int DISCOVERY_WINDOW_MS = 1500;
    /** Таймаут TCP-подключения к волонтёру. */
    public static final int CONNECT_TIMEOUT_MS = 3000;
    /** Сколько ждём ответа волонтёра, прежде чем перейти к следующему. */
    public static final int RING_TIMEOUT_MS = 15_000;

    /** Удержание кнопки вызова. */
    public static final int HOLD_TO_CALL_MS = 1200;

    /** Время получения координат, после которого берём запасной вариант. */
    public static final int LOCATION_TIMEOUT_MS = 4000;
    /** Последняя известная точка считается свежей, если ей не больше 2 минут. */
    public static final long LOCATION_MAX_AGE_MS = 2 * 60 * 1000L;

    /**
     * Тестовые координаты, если GPS недоступен (эмулятор, отказ в разрешении).
     * Замените на центр своего города для демо.
     */
    public static final double FALLBACK_LAT = 43.238949;
    public static final double FALLBACK_LON = 76.889709;

    /** Голос: 16 кГц, моно, 16 бит, кадры по 20 мс. */
    public static final int AUDIO_SAMPLE_RATE = 16_000;
    public static final int AUDIO_FRAME_MS = 20;
    /** Если голосовых пакетов нет дольше — показываем «Слабое соединение». */
    public static final long AUDIO_SILENCE_WARN_MS = 2500;
    /** Пока микрофон выключен, раз в столько шлём пакет «я на связи». */
    public static final long AUDIO_KEEPALIVE_MS = 500;
}
