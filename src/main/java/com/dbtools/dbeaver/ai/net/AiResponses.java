package com.dbtools.dbeaver.ai.net;

import com.dbtools.dbeaver.ai.json.MiniJson;

/** Разбор ответов /v1/chat/completions. Отдельный класс — чтобы AiClient оставался коротким. */
final class AiResponses {

    private static final int MAX_ERROR_BODY = 300;

    private AiResponses() {
    }

    /** Содержимое первого ответа ассистента или null, если структура не та. */
    static String content(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            return MiniJson.stringAt(MiniJson.parse(body), "choices[0].message.content");
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** Человекочитаемая ошибка: сначала error.message, иначе обрезанное тело. */
    static String errorMessage(int status, String body) {
        String message = null;
        if (body != null && !body.isBlank()) {
            try {
                message = MiniJson.stringAt(MiniJson.parse(body), "error.message");
            } catch (IllegalArgumentException ignored) {
                message = null;
            }
        }
        if (message == null || message.isBlank()) {
            message = truncate(body);
        }
        return "LLM вернул HTTP " + status + ": " + message;
    }

    private static String truncate(String body) {
        if (body == null) {
            return "(пустой ответ)";
        }
        String flat = body.replace('\n', ' ').replace('\r', ' ').trim();
        return flat.length() <= MAX_ERROR_BODY
            ? flat : flat.substring(0, MAX_ERROR_BODY) + "…";
    }
}
