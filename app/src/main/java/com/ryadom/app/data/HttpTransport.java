package com.ryadom.app.data;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** Запросы к backend/requests_api.py. */
final class HttpTransport implements Transport {

    private static final int TIMEOUT_MS = 4000;
    /** Сервер сам ждёт модель до 6 секунд. */
    private static final int VOICE_TIMEOUT_MS = 8000;

    private final String baseUrl;

    /** @param baseUrl «http://192.168.1.5:8080», без / на конце */
    HttpTransport(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    @Override
    public Response post(String path, String token, JSONObject body) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(baseUrl + "/v2" + path).openConnection();
        try {
            c.setRequestMethod("POST");
            c.setConnectTimeout(TIMEOUT_MS);
            c.setReadTimeout(path.equals("/voice") ? VOICE_TIMEOUT_MS : TIMEOUT_MS);
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            if (token != null) c.setRequestProperty("Authorization", "Bearer " + token);
            try (OutputStream out = c.getOutputStream()) {
                out.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }
            int code = c.getResponseCode();
            try (InputStream in = code < 400 ? c.getInputStream() : c.getErrorStream()) {
                return new Response(code, new JSONObject(read(in)));
            }
        } catch (JSONException e) {
            throw new IOException(com.ryadom.app.util.Lang.t("По этому адресу отвечает не сервер Janynda", "Бул даректе Janynda сервери жооп бербей жатат"), e);
        } finally {
            c.disconnect();
        }
    }

    private static String read(InputStream in) throws IOException {
        if (in == null) return "";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    @Override
    public String audioHost() {
        try {
            return new URL(baseUrl).getHost();
        } catch (IOException e) {
            return null;
        }
    }
}
