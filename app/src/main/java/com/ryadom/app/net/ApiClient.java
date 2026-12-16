package com.ryadom.app.net;

import android.os.Handler;
import android.os.Looper;

import com.ryadom.app.App;
import com.ryadom.app.util.Prefs;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

public class ApiClient {
    /** Адрес по умолчанию: эмулятор обращается к localhost компьютера через 10.0.2.2. */
    private static final String DEFAULT_ADDRESS = "10.0.2.2";
    private static final int DEFAULT_PORT = 8080;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    public interface Callback {
        void onSuccess(int code, String body);
        void onError(String error);
    }

    /** Базовый адрес из настроек. Порт и http:// можно не указывать. */
    public static String baseUrl(String address) {
        String a = address == null ? "" : address.trim();
        if (a.isEmpty()) a = DEFAULT_ADDRESS;
        while (a.endsWith("/")) a = a.substring(0, a.length() - 1);
        if (a.startsWith("http://") || a.startsWith("https://")) return a;
        return "http://" + a + (a.contains(":") ? "" : ":" + DEFAULT_PORT);
    }

    public static void get(String path, Callback cb) {
        request("GET", path, null, cb);
    }

    public static void postJson(String path, String jsonBody, Callback cb) {
        request("POST", path, jsonBody, cb);
    }

    private static void request(String method, String path, String jsonBody, Callback cb) {
        final String baseUrl = baseUrl(new Prefs(App.get()).serverAddress());
        new Thread(() -> {
            HttpURLConnection conn = null;
            try {
                URL url = new URL(baseUrl + path);
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod(method);
                conn.setConnectTimeout(7000);
                conn.setReadTimeout(7000);
                conn.setRequestProperty("Accept", "application/json");

                if (jsonBody != null) {
                    conn.setDoOutput(true);
                    conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                    try (OutputStream os = conn.getOutputStream()) {
                        os.write(jsonBody.getBytes(StandardCharsets.UTF_8));
                    }
                }

                int code = conn.getResponseCode();
                InputStream stream = (code >= 200 && code < 400)
                        ? conn.getInputStream()
                        : conn.getErrorStream();

                StringBuilder sb = new StringBuilder();
                if (stream != null) {
                    try (BufferedReader br = new BufferedReader(
                            new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                        String line;
                        while ((line = br.readLine()) != null) {
                            sb.append(line);
                        }
                    }
                }

                String responseText = sb.toString();
                MAIN.post(() -> cb.onSuccess(code, responseText));
            } catch (Exception e) {
                String msg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                MAIN.post(() -> cb.onError(msg));
            } finally {
                if (conn != null) {
                    conn.disconnect();
                }
            }
        }).start();
    }
}