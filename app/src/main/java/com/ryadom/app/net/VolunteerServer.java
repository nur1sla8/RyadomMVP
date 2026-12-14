package com.ryadom.app.net;

import android.content.Context;
import android.net.wifi.WifiManager;
import android.util.Log;

import com.ryadom.app.App;
import com.ryadom.app.Config;
import com.ryadom.app.model.GeoPoint;
import com.ryadom.app.util.Geo;

import org.json.JSONObject;

import java.io.IOException;
import java.net.BindException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * Сторона волонтёра «на линии»: отвечает на UDP-поиск и принимает TCP-вызовы.
 * Живёт в {@link App}; включается/выключается переключателем на экране волонтёра.
 */
public final class VolunteerServer {

    private static final String TAG = "VolunteerServer";

    public interface Listener {
        /** Все колбэки — в главном потоке. */
        void onIncoming(IncomingCall call);

        void onIncomingCancelled(IncomingCall call);

        void onAccepted(IncomingCall call);

        void onError(String message);
    }

    /** Входящий вызов, ожидающий решения волонтёра. */
    public static final class IncomingCall {
        public final String callerName;
        public final String helpType;
        public final double distanceM;
        public final long receivedAtMs;
        final CallConnection connection;
        final int callerAudioPort;

        IncomingCall(String callerName, String helpType, double distanceM, CallConnection connection, int callerAudioPort) {
            this.callerName = callerName;
            this.helpType = helpType;
            this.distanceM = distanceM;
            this.connection = connection;
            this.callerAudioPort = callerAudioPort;
            this.receivedAtMs = System.currentTimeMillis();
        }
    }

    private final Context ctx;
    private volatile boolean running;
    private volatile ServerSocket serverSocket;
    private volatile DatagramSocket discoverySocket;
    private WifiManager.MulticastLock multicastLock;

    private volatile String myId = "";
    private volatile String myName = "";
    private volatile GeoPoint myLocation;
    private volatile IncomingCall pending;
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();

    public VolunteerServer(Context ctx) {
        this.ctx = ctx.getApplicationContext();
    }

    /** Слушают и экран волонтёра, и экран входящего вызова. */
    public void addListener(Listener l) {
        if (!listeners.contains(l)) listeners.add(l);
    }

    public void removeListener(Listener l) {
        listeners.remove(l);
    }

    private void dispatch(Consumer<Listener> event) {
        App.runOnUi(() -> {
            for (Listener l : listeners) event.accept(l);
        });
    }

    public boolean isRunning() {
        return running;
    }

    public IncomingCall pending() {
        return pending;
    }

    public void updateLocation(GeoPoint location) {
        this.myLocation = location;
    }

    private boolean isBusy() {
        return pending != null || App.get().callSession().isActive();
    }

    /** Выйти на линию. Привязка портов — в фоне; ошибка придёт в onError. */
    public synchronized void start(String id, String name, GeoPoint location) {
        if (running) return;
        myId = id;
        myName = name;
        myLocation = location;
        running = true;
        acquireMulticastLock();
        new Thread(this::tcpLoop, "volunteer-tcp").start();
        new Thread(this::udpLoop, "volunteer-udp").start();
    }

    /** Уйти с линии. Ожидающий вызов отклоняется. */
    public synchronized void stop() {
        running = false;
        closeQuietly(serverSocket);
        if (discoverySocket != null) discoverySocket.close();
        IncomingCall p = pending;
        pending = null;
        if (p != null) p.connection.closeAfterSend(Protocol.msg(Protocol.T_DECLINE));
        releaseMulticastLock();
    }

    private void tcpLoop() {
        try (ServerSocket ss = new ServerSocket()) {
            ss.setReuseAddress(true);
            ss.bind(new InetSocketAddress(Config.TCP_PORT));
            serverSocket = ss;
            while (running) {
                Socket s = ss.accept();
                new Thread(() -> handleConnection(s), "volunteer-conn").start();
            }
        } catch (BindException e) {
            failStart("Порт " + Config.TCP_PORT + " занят. Закройте другие копии приложения.");
        } catch (IOException e) {
            if (running) failStart("Ошибка сети: " + e.getMessage());
        }
    }

    private void udpLoop() {
        try (DatagramSocket ds = new DatagramSocket(null)) {
            ds.setReuseAddress(true);
            ds.setBroadcast(true);
            ds.bind(new InetSocketAddress(Config.DISCOVERY_PORT));
            discoverySocket = ds;
            byte[] buf = new byte[1024];
            while (running) {
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                ds.receive(p);
                JSONObject o = Protocol.parse(new String(p.getData(), 0, p.getLength(), StandardCharsets.UTF_8));
                if (!Protocol.T_DISCOVER.equals(Protocol.type(o)) || isBusy()) continue;
                GeoPoint loc = myLocation;
                byte[] reply = Protocol.here(myId, myName, loc.lat, loc.lon, Config.TCP_PORT)
                        .toString().getBytes(StandardCharsets.UTF_8);
                ds.send(new DatagramPacket(reply, reply.length, p.getAddress(), p.getPort()));
            }
        } catch (BindException e) {
            failStart("Порт " + Config.DISCOVERY_PORT + " занят. Закройте другие копии приложения.");
        } catch (IOException e) {
            if (running) Log.w(TAG, "udp: " + e.getMessage());
        }
    }

    private void handleConnection(Socket s) {
        CallConnection conn;
        IncomingCall created;
        try {
            conn = new CallConnection(s);
            JSONObject first = conn.readBlocking(5000);
            if (!Protocol.T_CALL.equals(Protocol.type(first))) {
                conn.closeNow();
                return;
            }
            synchronized (this) {
                if (!running || isBusy()) {
                    conn.closeAfterSend(Protocol.msg(Protocol.T_BUSY));
                    return;
                }
                GeoPoint loc = myLocation;
                double dist = Geo.distanceM(loc.lat, loc.lon,
                        first.optDouble("lat", loc.lat), first.optDouble("lon", loc.lon));
                created = new IncomingCall(
                        first.optString("name", "Пользователь"),
                        first.optString("help", ""),
                        dist,
                        conn,
                        first.optInt("audioPort", 0));
                pending = created;
            }
        } catch (IOException e) {
            Log.d(TAG, "handshake failed: " + e.getMessage());
            closeQuietly(s);
            return;
        }

        final IncomingCall call = created;
        conn.startReader(new CallConnection.Listener() {
            @Override
            public void onMessage(JSONObject m) {
                if (Protocol.T_CANCEL.equals(Protocol.type(m))) cancelPending(call);
            }

            @Override
            public void onClosed() {
                cancelPending(call);
            }
        });
        dispatch(l -> l.onIncoming(call));
    }

    private void cancelPending(IncomingCall call) {
        synchronized (this) {
            if (pending != call) return;
            pending = null;
        }
        call.connection.closeNow();
        dispatch(l -> l.onIncomingCancelled(call));
    }

    /** «Принять». Звонок запускается в фоне, итог — onAccepted или onError. */
    public void accept(IncomingCall call) {
        synchronized (this) {
            if (pending != call) return;
            pending = null;
        }
        new Thread(() -> {
            DatagramSocket audioSocket = null;
            try {
                audioSocket = new DatagramSocket();
                App.get().callSession().startReal(call.connection, call.connection.remoteHost(),
                        call.callerAudioPort, audioSocket, call.callerName, call.distanceM, call.helpType, false);
                call.connection.sendNow(Protocol.accept(audioSocket.getLocalPort()));
                dispatch(l -> l.onAccepted(call));
            } catch (IOException e) {
                if (audioSocket != null) audioSocket.close();
                App.get().callSession().hangup();
                call.connection.closeNow();
                String msg = e.getMessage() == null ? "Не удалось начать звонок" : e.getMessage();
                dispatch(l -> l.onError(msg));
            }
        }, "volunteer-accept").start();
    }

    /** «Отклонить» или локальный таймаут. */
    public void decline(IncomingCall call) {
        synchronized (this) {
            if (pending != call) return;
            pending = null;
        }
        call.connection.closeAfterSend(Protocol.msg(Protocol.T_DECLINE));
    }

    private void failStart(String message) {
        stop();
        dispatch(l -> l.onError(message));
    }

    private void acquireMulticastLock() {
        // Некоторые прошивки фильтруют broadcast при выключенном экране без этой блокировки.
        WifiManager wm = (WifiManager) ctx.getSystemService(Context.WIFI_SERVICE);
        if (wm == null) return;
        multicastLock = wm.createMulticastLock("ryadom-discovery");
        multicastLock.setReferenceCounted(false);
        multicastLock.acquire();
    }

    private void releaseMulticastLock() {
        if (multicastLock != null && multicastLock.isHeld()) multicastLock.release();
        multicastLock = null;
    }

    private static void closeQuietly(java.io.Closeable c) {
        if (c == null) return;
        try {
            c.close();
        } catch (IOException ignored) {
        }
    }
}
