package com.ryadom.app.net;

import android.util.Log;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * TCP-канал сигнализации между двумя устройствами.
 * Отправка — через собственный однопоточный executor (можно вызывать из UI-потока),
 * приём — в фоновом потоке, сообщения уходят в {@link Listener} (в фоновом потоке!).
 */
public final class CallConnection {

    private static final String TAG = "CallConnection";

    public interface Listener {
        void onMessage(JSONObject message);

        /** Соединение оборвалось не по нашей инициативе. */
        void onClosed();
    }

    private final Socket socket;
    private final BufferedReader in;
    private final BufferedWriter out;
    private final ExecutorService writer = Executors.newSingleThreadExecutor();
    private volatile Listener listener;
    private volatile boolean closedByUs;
    private volatile boolean readerStarted;

    public CallConnection(Socket socket) throws IOException {
        this.socket = socket;
        socket.setTcpNoDelay(true);
        this.in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
        this.out = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
    }

    public String remoteHost() {
        return socket.getInetAddress().getHostAddress();
    }

    /** Синхронное чтение одного сообщения (только до startReader). Бросает SocketTimeoutException. */
    public JSONObject readBlocking(int timeoutMs) throws IOException {
        socket.setSoTimeout(Math.max(1, timeoutMs));
        while (true) {
            String line = in.readLine();
            if (line == null) throw new EOFException("peer closed");
            JSONObject o = Protocol.parse(line);
            if (o != null) return o;
        }
    }

    /** Синхронная отправка — только из фонового потока. */
    public void sendNow(JSONObject message) throws IOException {
        synchronized (out) {
            out.write(message.toString());
            out.write('\n');
            out.flush();
        }
    }

    /** Асинхронная отправка, ошибки только логируются (обрыв всё равно увидит читатель). */
    public void send(JSONObject message) {
        if (writer.isShutdown()) return;
        writer.execute(() -> {
            try {
                sendNow(message);
            } catch (IOException e) {
                Log.w(TAG, "send failed: " + e.getMessage());
            }
        });
    }

    public void setListener(Listener l) {
        this.listener = l;
    }

    public void startReader(Listener l) {
        this.listener = l;
        if (readerStarted) return;
        readerStarted = true;
        Thread t = new Thread(() -> {
            try {
                socket.setSoTimeout(0);
                String line;
                while ((line = in.readLine()) != null) {
                    JSONObject o = Protocol.parse(line);
                    Listener cur = listener;
                    if (o != null && cur != null) cur.onMessage(o);
                }
            } catch (IOException e) {
                Log.d(TAG, "reader stopped: " + e.getMessage());
            }
            Listener cur = listener;
            if (!closedByUs && cur != null) cur.onClosed();
            closeNow();
        }, "call-reader");
        t.setDaemon(true);
        t.start();
    }

    /** Отправить последнее сообщение и закрыть (асинхронно). */
    public void closeAfterSend(JSONObject last) {
        closedByUs = true;
        if (writer.isShutdown()) {
            closeNow();
            return;
        }
        writer.execute(() -> {
            try {
                if (last != null) sendNow(last);
            } catch (IOException ignored) {
            }
            closeNow();
        });
    }

    /** Немедленно закрыть сокет (разблокирует читающие потоки). Можно из любого потока. */
    public void closeNow() {
        closedByUs = true;
        try {
            socket.close();
        } catch (IOException ignored) {
        }
        writer.shutdown();
    }
}
