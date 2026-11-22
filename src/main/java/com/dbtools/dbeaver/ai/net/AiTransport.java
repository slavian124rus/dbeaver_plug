package com.dbtools.dbeaver.ai.net;

import java.io.IOException;

/** Единственная точка выхода в сеть. Реализация должна быть без редиректов. */
public interface AiTransport {

    /** @param bearerToken null, если аутентификацию выполняет шлюз. */
    Response send(String endpoint, String jsonBody, String bearerToken) throws IOException;

    final class Response {

        private final int status;
        private final String body;

        public Response(int status, String body) {
            this.status = status;
            this.body = body;
        }

        public int status() {
            return status;
        }

        public String body() {
            return body;
        }
    }
}
