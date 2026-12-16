package com.ryadom.app.data;

import org.json.JSONObject;

import java.io.IOException;

/** Куда уходят запросы репозитория: на сервер ({@link HttpTransport}) или в память ({@link LocalTransport}). */
interface Transport {

    final class Response {
        final int code;
        final JSONObject body;

        Response(int code, JSONObject body) {
            this.code = code;
            this.body = body;
        }
    }

    /** Блокирующий вызов, только из потока репозитория. token == null — до регистрации. */
    Response post(String path, String token, JSONObject body) throws IOException;

    String audioHost();
}
