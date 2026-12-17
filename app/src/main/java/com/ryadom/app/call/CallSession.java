package com.ryadom.app.call;

import android.content.Context;
import android.util.Log;

import com.ryadom.app.App;
import com.ryadom.app.Config;
import com.ryadom.app.audio.AudioLink;
import com.ryadom.app.model.HelpRequest;
import com.ryadom.app.net.CallConnection;
import com.ryadom.app.net.Protocol;
import com.ryadom.app.ui.Ui;

import org.json.JSONObject;

import java.io.IOException;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.util.function.Consumer;

/**
 * Единственный активный звонок приложения (синглтон в {@link App}).
 * Общая для обеих ролей: и звонящий, и волонтёр после «Принять» попадают сюда.
 */
public final class CallSession {

    private static final String TAG = "CallSession";

    public enum State { IDLE, ACTIVE, ENDED }

    public enum EndReason { LOCAL_HANGUP, REMOTE_HANGUP, CONNECTION_LOST, AUDIO_ERROR }

    public enum Quality { DEMO, GOOD, WEAK }

    public interface Listener {
        /** Всегда в главном потоке. */
        void onCallChanged();
    }

    private final Context ctx;

    private volatile State state = State.IDLE;
    private volatile EndReason endReason;
    private volatile String endMessage;
    private volatile boolean muted;
    private volatile boolean speakerOn;
    private volatile boolean peerMuted;

    private String peerName = "";
    private String helpType = "";
    private double distanceM;
    private boolean demo;
    private boolean caller;
    private long startedAtMs;

    private CallConnection connection;
    private AudioLink audio;
    private String requestId;
    private Consumer<EndReason> endHook;
    private Listener listener;

    public CallSession(Context ctx) {
        this.ctx = ctx.getApplicationContext();
    }

    /**
     * Запуск настоящего звонка. Вызывать из фонового потока.
     * Слушатель соединения ставится до старта аудио, чтобы не потерять hangup от собеседника.
     */
    public synchronized void startReal(CallConnection conn, String peerHost, int peerAudioPort,
                                       DatagramSocket audioSocket, String peerName, double distanceM,
                                       String helpType, boolean isCaller) throws IOException {
        reset(peerName, distanceM, helpType, false, isCaller);
        this.connection = conn;
        conn.startReader(new CallConnection.Listener() {
            @Override
            public void onMessage(JSONObject m) {
                String t = Protocol.type(m);
                if (Protocol.T_HANGUP.equals(t) || Protocol.T_CANCEL.equals(t)) {
                    end(EndReason.REMOTE_HANGUP, null);
                } else if (Protocol.T_MUTE.equals(t)) {
                    peerMuted = m.optBoolean("on", false);
                    notifyChanged();
                }
            }

            @Override
            public void onClosed() {
                end(EndReason.CONNECTION_LOST, null);
            }
        });

        AudioLink link = new AudioLink(ctx, audioSocket, InetAddress.getByName(peerHost), peerAudioPort,
                message -> end(EndReason.AUDIO_ERROR, message));
        try {
            link.start();
        } catch (IOException e) {
            state = State.ENDED;
            endReason = EndReason.AUDIO_ERROR;
            endMessage = e.getMessage();
            conn.closeAfterSend(Protocol.msg(Protocol.T_HANGUP));
            notifyChanged();
            throw e;
        }
        this.audio = link;
        state = State.ACTIVE;
        notifyChanged();
    }

    /**
     * Звонок через сервер. Вызывать из фонового потока.
     *
     * @param server  null — режим без сервера: экран звонка работает, голоса нет
     * @param onEnded вызывается один раз при любом завершении
     */
    public synchronized void startRelay(HelpRequest r, InetAddress server, boolean isCaller,
                                        Consumer<EndReason> onEnded) throws IOException {
        if (state == State.ACTIVE) throw new IOException(com.ryadom.app.util.Lang.t("Уже идёт другой звонок", "Башка чалуу жүрүп жатат"));
        String help = r.description.isEmpty() ? androidx.core.content.ContextCompat.getContextForLanguage(ctx).getString(Ui.categoryLabel(r.category)) : r.description;
        reset(isCaller ? r.volunteerName : r.requesterName, r.distanceM, help, server == null, isCaller);
        requestId = r.id;
        if (server != null) {
            AudioLink link = new AudioLink(ctx, new DatagramSocket(), server, r.audioPort, parseHex(r.audioKey),
                    message -> end(EndReason.AUDIO_ERROR, message),
                    on -> {
                        peerMuted = on;
                        notifyChanged();
                    });
            try {
                link.start();
            } catch (IOException | RuntimeException e) {
                link.stop();
                throw e;
            }
            audio = link;
        }
        endHook = onEnded;
        state = State.ACTIVE;
        notifyChanged();
    }

    /** Сервер сообщил, что разговор по этой заявке окончен. */
    public void endByPeer(String endedRequestId, EndReason reason) {
        synchronized (this) {
            if (!endedRequestId.equals(requestId)) return;
        }
        end(reason, null);
    }

    private static byte[] parseHex(String hex) {
        byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++) out[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        return out;
    }

    private void reset(String peerName, double distanceM, String helpType, boolean demo, boolean isCaller) {
        this.peerName = peerName;
        this.distanceM = distanceM;
        this.helpType = helpType;
        this.demo = demo;
        this.caller = isCaller;
        this.startedAtMs = System.currentTimeMillis();
        this.muted = false;
        this.speakerOn = false;
        this.peerMuted = false;
        this.endReason = null;
        this.endMessage = null;
        this.connection = null;
        this.audio = null;
        this.requestId = null;
        this.endHook = null;
    }

    /** Пользователь нажал «Завершить». Можно из UI-потока. */
    public void hangup() {
        end(EndReason.LOCAL_HANGUP, null);
    }

    private void end(EndReason reason, String message) {
        final CallConnection conn;
        final AudioLink link;
        final Consumer<EndReason> hook;
        synchronized (this) {
            if (state != State.ACTIVE) return;
            state = State.ENDED;
            endReason = reason;
            endMessage = message;
            conn = connection;
            link = audio;
            hook = endHook;
            endHook = null;
            connection = null;
            audio = null;
        }
        Log.i(TAG, "call ended: " + reason);
        if (conn != null) {
            if (reason == EndReason.LOCAL_HANGUP || reason == EndReason.AUDIO_ERROR) {
                conn.closeAfterSend(Protocol.msg(Protocol.T_HANGUP));
            } else {
                conn.closeNow();
            }
        }
        if (link != null) {
            // Остановка аудио ждёт потоки — не делаем это в UI-потоке.
            new Thread(link::stop, "audio-stop").start();
        }
        if (hook != null) hook.accept(reason);
        notifyChanged();
    }

    public void setMuted(boolean on) {
        muted = on;
        AudioLink link = audio;
        if (link != null) link.setMuted(on);
        CallConnection conn = connection;
        if (conn != null) conn.send(Protocol.mute(on));
        notifyChanged();
    }

    public void setSpeaker(boolean on) {
        speakerOn = on;
        AudioLink link = audio;
        if (link != null) link.setSpeaker(on);
        notifyChanged();
    }

    public Quality quality() {
        if (demo) return Quality.DEMO;
        AudioLink link = audio;
        if (link == null) return Quality.WEAK;
        return link.silenceMs() > Config.AUDIO_SILENCE_WARN_MS ? Quality.WEAK : Quality.GOOD;
    }

    public void setListener(Listener l) {
        this.listener = l;
    }

    private void notifyChanged() {
        App.runOnUi(() -> {
            Listener l = listener;
            if (l != null) l.onCallChanged();
        });
    }

    public boolean isActive() {
        return state == State.ACTIVE;
    }

    public State state() {
        return state;
    }

    public EndReason endReason() {
        return endReason;
    }

    public String endMessage() {
        return endMessage;
    }

    public boolean isMuted() {
        return muted;
    }

    public boolean isSpeakerOn() {
        return speakerOn;
    }

    public boolean isPeerMuted() {
        return peerMuted;
    }

    public synchronized String peerName() {
        return peerName;
    }

    /** Заявка, по которой идёт звонок; null при прямом соединении. */
    public synchronized String requestId() {
        return requestId;
    }

    public synchronized String helpType() {
        return helpType;
    }

    public synchronized double distanceM() {
        return distanceM;
    }

    public synchronized boolean isDemo() {
        return demo;
    }

    public synchronized boolean isCaller() {
        return caller;
    }

    public synchronized long startedAtMs() {
        return startedAtMs;
    }
}
