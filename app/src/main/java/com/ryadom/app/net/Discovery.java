package com.ryadom.app.net;

import android.util.Log;

import com.ryadom.app.Config;
import com.ryadom.app.model.Volunteer;

import org.json.JSONObject;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Поиск волонтёров «на линии» в локальной сети: широковещательный UDP-запрос, ответы собираем
 * {@link Config#DISCOVERY_WINDOW_MS}. Если сеть режет broadcast — дополнительно шлём запрос на ручной IP.
 * Блокирующий вызов, только из фонового потока.
 */
public final class Discovery {

    private static final String TAG = "Discovery";

    private Discovery() {
    }

    public static List<Volunteer> find(String manualIp, String selfId, AtomicBoolean cancelled) {
        Map<String, Volunteer> found = new LinkedHashMap<>();
        byte[] request = Protocol.discover().toString().getBytes(StandardCharsets.UTF_8);

        List<InetAddress> targets = new ArrayList<>(broadcastAddresses());
        try {
            targets.add(InetAddress.getByName("255.255.255.255"));
            if (manualIp != null && !manualIp.isEmpty()) {
                targets.add(InetAddress.getByName(manualIp));
            }
        } catch (IOException e) {
            Log.w(TAG, "bad address: " + e.getMessage());
        }

        try (DatagramSocket socket = new DatagramSocket()) {
            socket.setBroadcast(true);
            socket.setSoTimeout(200);
            long start = System.currentTimeMillis();
            long nextSend = start;
            byte[] buf = new byte[2048];

            while (!cancelled.get() && System.currentTimeMillis() - start < Config.DISCOVERY_WINDOW_MS) {
                long now = System.currentTimeMillis();
                if (now >= nextSend) {
                    // Повторяем запрос трижды: UDP-пакеты в Wi-Fi иногда теряются.
                    for (InetAddress target : targets) {
                        try {
                            socket.send(new DatagramPacket(request, request.length, target, Config.DISCOVERY_PORT));
                        } catch (IOException e) {
                            Log.d(TAG, "send to " + target + " failed: " + e.getMessage());
                        }
                    }
                    nextSend = now + Config.DISCOVERY_WINDOW_MS / 3;
                }
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                try {
                    socket.receive(p);
                } catch (SocketTimeoutException e) {
                    continue;
                }
                JSONObject o = Protocol.parse(new String(p.getData(), 0, p.getLength(), StandardCharsets.UTF_8));
                if (!Protocol.T_HERE.equals(Protocol.type(o))) continue;
                String id = o.optString("id");
                if (id.isEmpty() || id.equals(selfId)) continue;
                found.put(id, Volunteer.real(
                        id,
                        o.optString("name", "Волонтёр"),
                        o.optDouble("lat", Config.FALLBACK_LAT),
                        o.optDouble("lon", Config.FALLBACK_LON),
                        p.getAddress().getHostAddress(),
                        o.optInt("port", Config.TCP_PORT)));
            }
        } catch (IOException e) {
            Log.w(TAG, "discovery failed: " + e.getMessage());
        }
        return new ArrayList<>(found.values());
    }

    /** Широковещательные адреса всех активных IPv4-интерфейсов (Wi-Fi, точка доступа). */
    public static List<InetAddress> broadcastAddresses() {
        List<InetAddress> result = new ArrayList<>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InterfaceAddress ia : ni.getInterfaceAddresses()) {
                    if (ia.getAddress() instanceof Inet4Address && ia.getBroadcast() != null) {
                        result.add(ia.getBroadcast());
                    }
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "interfaces: " + e.getMessage());
        }
        return result;
    }

    /** Локальный IPv4 этого устройства — показываем волонтёру для ручного ввода. */
    public static String localIpv4() {
        try {
            String fallback = null;
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InterfaceAddress ia : ni.getInterfaceAddresses()) {
                    InetAddress a = ia.getAddress();
                    if (!(a instanceof Inet4Address)) continue;
                    String name = ni.getName();
                    if (name.startsWith("wlan") || name.startsWith("ap") || name.startsWith("swlan")) {
                        return a.getHostAddress();
                    }
                    if (fallback == null) fallback = a.getHostAddress();
                }
            }
            return fallback;
        } catch (Exception e) {
            return null;
        }
    }
}
