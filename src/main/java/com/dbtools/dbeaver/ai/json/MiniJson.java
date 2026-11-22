package com.dbtools.dbeaver.ai.json;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Минимальный JSON: экранирование, разбор и доступ по пути "choices[0].message.content".
 * Заменяет Gson/Jackson, чтобы в бандле не было сторонних зависимостей.
 */
public final class MiniJson {

    private MiniJson() {
    }

    /** Строка в кавычках с корректным экранированием; null -> литерал null. */
    public static String quote(String value) {
        if (value == null) {
            return "null";
        }
        StringBuilder sb = new StringBuilder(value.length() + 16);
        sb.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                case '\b': sb.append("\\b"); break;
                case '\f': sb.append("\\f"); break;
                default:
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
            }
        }
        return sb.append('"').toString();
    }

    /** Разбор в Map/List/String/Long/Double/Boolean/null. */
    public static Object parse(String json) {
        return new JsonParser(json).parseDocument();
    }

    /** Доступ по пути "choices[0].message.content"; null, если путь не найден. */
    public static Object path(Object root, String path) {
        Object current = root;
        for (String token : tokenize(path)) {
            if (current == null) {
                return null;
            }
            if (token.startsWith("[")) {
                if (!(current instanceof List)) {
                    return null;
                }
                int index = Integer.parseInt(token.substring(1, token.length() - 1));
                List<?> list = (List<?>) current;
                if (index < 0 || index >= list.size()) {
                    return null;
                }
                current = list.get(index);
            } else {
                if (!(current instanceof Map)) {
                    return null;
                }
                current = ((Map<?, ?>) current).get(token);
            }
        }
        return current;
    }

    public static String stringAt(Object root, String path) {
        Object value = path(root, path);
        return value instanceof String ? (String) value : null;
    }

    private static List<String> tokenize(String path) {
        List<String> tokens = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < path.length(); i++) {
            char c = path.charAt(i);
            if (c == '.') {
                if (sb.length() > 0) {
                    tokens.add(sb.toString());
                    sb.setLength(0);
                }
            } else if (c == '[') {
                if (sb.length() > 0) {
                    tokens.add(sb.toString());
                    sb.setLength(0);
                }
                sb.append('[');
            } else if (c == ']') {
                sb.append(']');
                tokens.add(sb.toString());
                sb.setLength(0);
            } else {
                sb.append(c);
            }
        }
        if (sb.length() > 0) {
            tokens.add(sb.toString());
        }
        return tokens;
    }
}
