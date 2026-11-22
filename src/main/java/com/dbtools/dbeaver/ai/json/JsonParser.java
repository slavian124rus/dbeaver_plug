package com.dbtools.dbeaver.ai.json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Рекурсивный разбор JSON. Пакетно-приватный: используется только из MiniJson. */
final class JsonParser {

    private final String src;
    private int index;

    JsonParser(String src) {
        this.src = src;
    }

    Object parseDocument() {
        Object value = parseValue();
        skipWhitespace();
        if (index < src.length()) {
            throw new IllegalArgumentException("Лишние данные в JSON на позиции " + index);
        }
        return value;
    }

    private Object parseValue() {
        skipWhitespace();
        char c = peek();
        switch (c) {
            case '{': return parseObject();
            case '[': return parseArray();
            case '"': return parseString();
            case 't': literal("true"); return Boolean.TRUE;
            case 'f': literal("false"); return Boolean.FALSE;
            case 'n': literal("null"); return null;
            default: return parseNumber();
        }
    }

    private Map<String, Object> parseObject() {
        Map<String, Object> map = new LinkedHashMap<>();
        index++; // {
        skipWhitespace();
        if (peek() == '}') {
            index++;
            return map;
        }
        while (true) {
            skipWhitespace();
            String key = parseString();
            skipWhitespace();
            expect(':');
            map.put(key, parseValue());
            skipWhitespace();
            char c = next();
            if (c == '}') {
                return map;
            }
            if (c != ',') {
                throw new IllegalArgumentException("Ожидалось , или } на позиции " + index);
            }
        }
    }

    private List<Object> parseArray() {
        List<Object> list = new ArrayList<>();
        index++; // [
        skipWhitespace();
        if (peek() == ']') {
            index++;
            return list;
        }
        while (true) {
            list.add(parseValue());
            skipWhitespace();
            char c = next();
            if (c == ']') {
                return list;
            }
            if (c != ',') {
                throw new IllegalArgumentException("Ожидалось , или ] на позиции " + index);
            }
        }
    }

    private String parseString() {
        expect('"');
        StringBuilder sb = new StringBuilder();
        while (true) {
            char c = next();
            if (c == '"') {
                return sb.toString();
            }
            if (c != '\\') {
                sb.append(c);
                continue;
            }
            char esc = next();
            switch (esc) {
                case '"': sb.append('"'); break;
                case '\\': sb.append('\\'); break;
                case '/': sb.append('/'); break;
                case 'b': sb.append('\b'); break;
                case 'f': sb.append('\f'); break;
                case 'n': sb.append('\n'); break;
                case 'r': sb.append('\r'); break;
                case 't': sb.append('\t'); break;
                case 'u':
                    if (index + 4 > src.length()) {
                        throw new IllegalArgumentException("Обрыв \\u-escape");
                    }
                    sb.append((char) Integer.parseInt(src.substring(index, index + 4), 16));
                    index += 4;
                    break;
                default:
                    throw new IllegalArgumentException("Неизвестный escape \\" + esc);
            }
        }
    }

    private Object parseNumber() {
        int start = index;
        while (index < src.length() && "+-0123456789.eE".indexOf(src.charAt(index)) >= 0) {
            index++;
        }
        String raw = src.substring(start, index);
        if (raw.isEmpty()) {
            throw new IllegalArgumentException("Ожидалось значение на позиции " + start);
        }
        if (raw.indexOf('.') < 0 && raw.indexOf('e') < 0 && raw.indexOf('E') < 0) {
            return Long.valueOf(raw);
        }
        return Double.valueOf(raw);
    }

    private void skipWhitespace() {
        while (index < src.length() && " \t\n\r".indexOf(src.charAt(index)) >= 0) {
            index++;
        }
    }

    private char peek() {
        if (index >= src.length()) {
            throw new IllegalArgumentException("Неожиданный конец JSON");
        }
        return src.charAt(index);
    }

    private char next() {
        char c = peek();
        index++;
        return c;
    }

    private void expect(char expected) {
        if (next() != expected) {
            throw new IllegalArgumentException("Ожидался " + expected + " на позиции " + (index - 1));
        }
    }

    private void literal(String text) {
        if (!src.startsWith(text, index)) {
            throw new IllegalArgumentException("Ожидалось " + text + " на позиции " + index);
        }
        index += text.length();
    }
}
