package com.dbtools.dbeaver.ai.sql;

/**
 * Убирает markdown-обёртку из ответа модели, чтобы в редактор попал чистый код.
 * Модели часто возвращают ```sql ... ```, несмотря на просьбу этого не делать.
 */
public final class CodeFences {

    private CodeFences() {
    }

    public static String strip(String text) {
        if (text == null) {
            return "";
        }
        String trimmed = text.trim();
        if (!trimmed.startsWith("```")) {
            return text;
        }
        int firstLineEnd = trimmed.indexOf('\n');
        if (firstLineEnd < 0) {
            return text;
        }
        String body = trimmed.substring(firstLineEnd + 1);
        int closing = body.lastIndexOf("```");
        if (closing >= 0) {
            body = body.substring(0, closing);
        }
        return body.stripTrailing();
    }
}
