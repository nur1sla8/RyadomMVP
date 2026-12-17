package com.ryadom.app.audio;

import android.annotation.SuppressLint;
import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaRecorder;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.NoiseSuppressor;
import android.os.Build;
import android.util.Log;

import com.ryadom.app.Config;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.util.Arrays;

/**
 * Голос по UDP — напрямую собеседнику или через сервер (тогда каждый пакет начинается с ключа звонка): сырые PCM-кадры 16 кГц / 16 бит / моно по 20 мс (~32 КБ/с).
 * Для локальной Wi-Fi-сети этого достаточно; кодек (Opus) и джиттер-буфер — следующий шаг.
 */
public final class AudioLink {

    private static final String TAG = "AudioLink";

    public interface ErrorListener {
        void onAudioError(String message);
    }

    public interface PeerMuteListener {
        void onPeerMuted(boolean muted);
    }

    private final Context ctx;
    private final DatagramSocket socket;
    private final InetAddress peer;
    private final int peerPort;
    private final ErrorListener errorListener;
    private final byte[] key;
    private final PeerMuteListener muteListener;
    private final AudioManager audioManager;

    private AudioRecord record;
    private AudioTrack track;
    private AcousticEchoCanceler aec;
    private NoiseSuppressor ns;
    private Thread sender;
    private Thread receiver;

    private volatile boolean running;
    private volatile boolean muted;
    private volatile long lastPacketAt;
    private int previousAudioMode = AudioManager.MODE_NORMAL;

    public AudioLink(Context ctx, DatagramSocket socket, InetAddress peer, int peerPort, ErrorListener errorListener) {
        this(ctx, socket, peer, peerPort, new byte[0], errorListener, null);
    }

    /** @param key ключ звонка для пересылки через сервер; пустой при прямом соединении */
    public AudioLink(Context ctx, DatagramSocket socket, InetAddress peer, int peerPort, byte[] key,
                     ErrorListener errorListener, PeerMuteListener muteListener) {
        this.key = key;
        this.muteListener = muteListener;
        this.ctx = ctx.getApplicationContext();
        this.socket = socket;
        this.peer = peer;
        this.peerPort = peerPort;
        this.errorListener = errorListener;
        this.audioManager = (AudioManager) this.ctx.getSystemService(Context.AUDIO_SERVICE);
    }

    /** Запуск записи и воспроизведения. Бросает исключение, если микрофон/динамик недоступны. */
    @SuppressLint("MissingPermission") // разрешение проверяется до звонка; SecurityException ловим
    public void start() throws IOException {
        int rate = Config.AUDIO_SAMPLE_RATE;
        int frameBytes = rate * Config.AUDIO_FRAME_MS / 1000 * 2;

        int minRec = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        int minPlay = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (minRec <= 0 || minPlay <= 0) throw new IOException(com.ryadom.app.util.Lang.t("Формат аудио не поддерживается", "Аудио форматы колдоого алынбайт"));

        if (audioManager != null) {
            previousAudioMode = audioManager.getMode();
            audioManager.setMode(AudioManager.MODE_IN_COMMUNICATION);
        }

        try {
            record = new AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, rate,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(minRec, frameBytes * 4));
        } catch (SecurityException e) {
            restoreAudioMode();
            throw new IOException(com.ryadom.app.util.Lang.t("Нет доступа к микрофону", "Микрофонго уруксат жок"));
        }
        if (record.getState() != AudioRecord.STATE_INITIALIZED) {
            record.release();
            record = null;
            restoreAudioMode();
            throw new IOException(com.ryadom.app.util.Lang.t("Микрофон недоступен", "Микрофон жеткиликсиз"));
        }

        if (AcousticEchoCanceler.isAvailable()) {
            aec = AcousticEchoCanceler.create(record.getAudioSessionId());
            if (aec != null) aec.setEnabled(true);
        }
        if (NoiseSuppressor.isAvailable()) {
            ns = NoiseSuppressor.create(record.getAudioSessionId());
            if (ns != null) ns.setEnabled(true);
        }

        track = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build())
                .setAudioFormat(new AudioFormat.Builder()
                        .setSampleRate(rate)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build())
                .setBufferSizeInBytes(Math.max(minPlay, frameBytes * 4))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build();
        if (track.getState() != AudioTrack.STATE_INITIALIZED) {
            stop();
            throw new IOException(com.ryadom.app.util.Lang.t("Динамик недоступен", "Динамик жеткиликсиз"));
        }

        running = true;
        lastPacketAt = System.currentTimeMillis();
        record.startRecording();
        track.play();

        sender = new Thread(() -> sendLoop(frameBytes), "audio-send");
        receiver = new Thread(this::receiveLoop, "audio-recv");
        sender.start();
        receiver.start();
    }

    private void sendLoop(int frameBytes) {
        byte[] frame = Arrays.copyOf(key, key.length + frameBytes);
        byte[] keepalive = Arrays.copyOf(key, key.length + 1);
        long lastKeepalive = 0;
        while (running) {
            int n = record.read(frame, key.length, frameBytes);
            if (n <= 0) {
                if (n == AudioRecord.ERROR_INVALID_OPERATION || n == AudioRecord.ERROR_DEAD_OBJECT) {
                    fail(com.ryadom.app.util.Lang.t("Микрофон перестал отвечать", "Микрофон жооп бербей калды"));
                    return;
                }
                continue;
            }
            try {
                if (muted) {
                    long now = System.currentTimeMillis();
                    if (now - lastKeepalive >= Config.AUDIO_KEEPALIVE_MS) {
                        socket.send(new DatagramPacket(keepalive, keepalive.length, peer, peerPort));
                        lastKeepalive = now;
                    }
                } else {
                    socket.send(new DatagramPacket(frame, key.length + n, peer, peerPort));
                }
            } catch (IOException e) {
                if (socket.isClosed()) return;
                // Временная ошибка сети (например, переключение Wi-Fi) — не рвём звонок.
                Log.d(TAG, "send: " + e.getMessage());
            }
        }
    }

    private void receiveLoop() {
        byte[] buf = new byte[4096];
        boolean lastPeerMuted = false;
        try {
            socket.setSoTimeout(500);
        } catch (IOException ignored) {
        }
        while (running) {
            DatagramPacket p = new DatagramPacket(buf, buf.length);
            try {
                socket.receive(p);
            } catch (SocketTimeoutException e) {
                continue;
            } catch (IOException e) {
                if (running) Log.d(TAG, "receive: " + e.getMessage());
                return;
            }
            if (!peer.equals(p.getAddress())) continue;
            lastPacketAt = System.currentTimeMillis();
            if (muteListener != null) {
                boolean peerMuted = p.getLength() == 1; // собеседник шлёт только «я на связи»
                if (peerMuted != lastPeerMuted) {
                    lastPeerMuted = peerMuted;
                    muteListener.onPeerMuted(peerMuted);
                }
            }
            int len = p.getLength() & ~1; // целое число 16-битных сэмплов
            if (len >= 2 && track != null) {
                track.write(buf, 0, len);
            }
        }
    }

    private void fail(String message) {
        if (!running) return;
        Log.w(TAG, message);
        if (errorListener != null) errorListener.onAudioError(message);
    }

    public void setMuted(boolean muted) {
        this.muted = muted;
    }

    @SuppressWarnings("deprecation")
    public void setSpeaker(boolean on) {
        if (audioManager == null) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (on) {
                for (AudioDeviceInfo d : audioManager.getAvailableCommunicationDevices()) {
                    if (d.getType() == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) {
                        audioManager.setCommunicationDevice(d);
                        return;
                    }
                }
            } else {
                audioManager.clearCommunicationDevice();
            }
        } else {
            audioManager.setSpeakerphoneOn(on);
        }
    }

    /** Сколько миллисекунд не было пакетов от собеседника. */
    public long silenceMs() {
        return System.currentTimeMillis() - lastPacketAt;
    }

    public void stop() {
        running = false;
        socket.close(); // разблокирует receive()
        joinQuietly(sender);
        joinQuietly(receiver);
        if (record != null) {
            try {
                record.stop();
            } catch (IllegalStateException ignored) {
            }
            record.release();
            record = null;
        }
        if (track != null) {
            try {
                track.stop();
            } catch (IllegalStateException ignored) {
            }
            track.release();
            track = null;
        }
        if (aec != null) {
            aec.release();
            aec = null;
        }
        if (ns != null) {
            ns.release();
            ns = null;
        }
        setSpeaker(false);
        restoreAudioMode();
    }

    private void restoreAudioMode() {
        if (audioManager != null) audioManager.setMode(previousAudioMode);
    }

    private static void joinQuietly(Thread t) {
        if (t == null || t == Thread.currentThread()) return;
        try {
            t.join(700);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
