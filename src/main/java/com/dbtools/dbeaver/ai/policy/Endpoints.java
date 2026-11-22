package com.dbtools.dbeaver.ai.policy;

/**
 * Приводит адрес API к полному виду.
 * Пользователь обычно вставляет только base_url (как у OpenAI-совместимых провайдеров:
 * https://plusvibeapi.com/v1), поэтому путь /chat/completions дописывается автоматически.
 */
public final class Endpoints {

    private static final String CHAT_PATH = "/chat/completions";

    private Endpoints() {
    }

    /** https://host/v1 -> https://host/v1/chat/completions; полный путь не меняется. */
    public static String normalize(String raw) {
        if (raw == null) {
            return null;
        }
        String value = raw.trim();
        if (value.isEmpty()) {
            return value;
        }
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        if (value.isEmpty()) {
            return value;
        }
        String lower = value.toLowerCase();
        if (lower.endsWith(CHAT_PATH)) {
            return value;
        }
        return value + CHAT_PATH;
    }

    /** true, если адрес уже содержит путь до chat/completions. */
    public static boolean isComplete(String raw) {
        return raw != null && raw.trim().toLowerCase().endsWith(CHAT_PATH);
    }
}
