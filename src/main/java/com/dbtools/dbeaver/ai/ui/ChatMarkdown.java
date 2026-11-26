package com.dbtools.dbeaver.ai.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Текст и диапазоны оформления для SWT. HTML и внешние ресурсы не интерпретируются. */
public final class ChatMarkdown {
    static final int BOLD = 1;
    static final int ITALIC = 2;
    static final int INLINE_CODE = 4;
    static final int SQL_KEYWORD = 8;
    static final int MASKED = 16;
    private static final Pattern FENCE = Pattern.compile("^ {0,3}([\u0060~]{3,})([^\\r\\n]*)$");
    private static final Pattern HEADING = Pattern.compile("^ {0,3}(#{1,6})\\s+(.+?)\\s*$");
    private static final Pattern BULLET = Pattern.compile("^(\\s*)[-+*]\\s+(.+)$");
    private static final Pattern ORDERED = Pattern.compile("^(\\s*)(\\d+)[.)]\\s+(.+)$");
    private static final Pattern DIVIDER = Pattern.compile("^ {0,3}(?:-{3,}|_{3,}|\\*{3})\\s*$");
    private static final Pattern SQL = Pattern.compile(
        "(?i)\\b(SELECT|WITH|FROM|WHERE|JOIN|LEFT|RIGHT|INNER|OUTER|ON|AS|UNION|ALL|GROUP|BY|"
        + "ORDER|LIMIT|CREATE|ALTER|FUNCTION|PROCEDURE|STABLE|IMMUTABLE|VOLATILE|RETURNS|LANGUAGE|"
        + "BEGIN|END|RETURN|CASE|WHEN|THEN|ELSE|AND|OR|IN|IS|NULL|INSERT|UPDATE|DELETE|INTO|VALUES|SET)\\b");

    public record Span(int start, int length, int emphasis) {}
    public record Line(int start, int length, int heading, boolean code, boolean caption, boolean quote) {}
    public record Document(String text, List<Span> spans, List<Line> lines) {}

    private final StringBuilder text = new StringBuilder();
    private final List<Span> spans = new ArrayList<>();
    private final List<Line> lines = new ArrayList<>();

    private ChatMarkdown() {}

    public static Document parse(String markdown) {
        ChatMarkdown document = new ChatMarkdown();
        String fence = "";
        boolean sql = false;
        for (String line : markdown.stripTrailing().split("\\R", -1)) {
            Matcher marker = FENCE.matcher(line);
            if (marker.matches() && uniform(marker.group(1))) {
                String sequence = marker.group(1);
                String info = marker.group(2).strip();
                if (fence.isEmpty()) {
                    fence = sequence;
                    sql = info.matches("(?i)sql|postgresql|postgres|plpgsql|tsql|mysql|sqlite");
                    document.line(sql ? "SQL" : "Код", 0, true, true, false, false);
                    continue;
                }
                if (info.isEmpty() && sequence.charAt(0) == fence.charAt(0)
                        && sequence.length() >= fence.length()) {
                    fence = "";
                    continue;
                }
            }
            if (!fence.isEmpty()) {
                document.line(line, 0, true, false, false, sql);
            } else {
                document.markdownLine(line);
            }
        }
        return new Document(document.text.toString(), List.copyOf(document.spans), List.copyOf(document.lines));
    }

    private static boolean uniform(String sequence) {
        return sequence.chars().allMatch(character -> character == sequence.charAt(0));
    }

    private void markdownLine(String line) {
        Matcher heading = HEADING.matcher(line);
        Matcher unordered = BULLET.matcher(line);
        Matcher ordered = ORDERED.matcher(line);
        if (heading.matches()) {
            String title = heading.group(2).replaceFirst("\\s+#+\\s*$", "");
            line(title, heading.group(1).length(), false, false, false, false);
        } else if (unordered.matches()) {
            line(unordered.group(1) + "•  " + unordered.group(2), 0, false, false, false, false);
        } else if (ordered.matches()) {
            line(ordered.group(1) + ordered.group(2) + ".  " + ordered.group(3),
                0, false, false, false, false);
        } else if (line.stripLeading().startsWith("> ")) {
            line(line.stripLeading().substring(2), 0, false, false, true, false);
        } else if (DIVIDER.matcher(line).matches()) {
            line("──────────", 0, false, false, true, false);
        } else {
            line(line, 0, false, false, false, false);
        }
    }

    private void line(String raw, int heading, boolean code, boolean caption, boolean quote, boolean sql) {
        if (!lines.isEmpty()) {
            text.append('\n');
        }
        int start = text.length();
        if (code) {
            text.append(raw);
            if (sql) {
                Matcher matcher = SQL.matcher(raw);
                while (matcher.find()) {
                    spans.add(new Span(start + matcher.start(), matcher.group().length(), SQL_KEYWORD));
                }
            }
        } else {
            inline(raw, 0, raw.length(), 0, 0);
        }
        lines.add(new Line(start, text.length() - start, heading, code, caption, quote));
    }

    private void inline(String value, int start, int end, int emphasis, int depth) {
        int plain = start;
        for (int i = start; i < end && depth < 8;) {
            char c = value.charAt(i);
            if (c == '\\' && i + 1 < end && "\\\u0060*_#{}[]()!+-.".indexOf(value.charAt(i + 1)) >= 0) {
                append(value, plain, i, emphasis);
                append(value, i + 1, i + 2, emphasis);
                plain = i += 2;
                continue;
            }
            if (c != 96 && c != '*' && c != '_') {
                i++;
                continue;
            }
            int width = run(value, i, end, c);
            int inside = i + width;
            if (c == '*' && width == 5) {
                append(value, plain, i, emphasis);
                append(value, i, inside, emphasis | MASKED);
                plain = i = inside;
                continue;
            }
            boolean canOpen = inside < end && !Character.isWhitespace(value.charAt(inside))
                && (c != '_' || i == start || !Character.isLetterOrDigit(value.charAt(i - 1)));
            if (c == 96 || (canOpen && width <= 3)) {
                int close = closing(value, inside, end, c, width);
                if (close > inside) {
                    append(value, plain, i, emphasis);
                    if (c == 96) {
                        append(value, inside, close, emphasis | INLINE_CODE);
                    } else {
                        int style = width == 1 ? ITALIC : width == 2 ? BOLD : BOLD | ITALIC;
                        inline(value, inside, close, emphasis | style, depth + 1);
                    }
                    plain = i = close + width;
                    continue;
                }
            }
            i = inside;
        }
        append(value, plain, end, emphasis);
    }

    private static int closing(String value, int start, int end, char character, int width) {
        for (int i = start; i < end;) {
            char c = value.charAt(i);
            if (c == '\\' && character != 96) {
                i += 2;
            } else if (c == 96 && character != 96) {
                int count = run(value, i, end, c);
                int codeEnd = closing(value, i + count, end, c, count);
                i = codeEnd < 0 ? i + count : codeEnd + count;
            } else if (c == character) {
                int length = run(value, i, end, character);
                if (length == width && (character == 96 || (i > start
                        && !Character.isWhitespace(value.charAt(i - 1))
                        && (character != '_' || i + width == end
                            || !Character.isLetterOrDigit(value.charAt(i + width)))))) {
                    return i;
                }
                i += length;
            } else {
                i++;
            }
        }
        return -1;
    }

    private static int run(String value, int offset, int end, char character) {
        int current = offset + 1;
        while (current < end && value.charAt(current) == character) {
            current++;
        }
        return current - offset;
    }

    private void append(String value, int start, int end, int emphasis) {
        if (end > start) {
            if (emphasis != 0) {
                spans.add(new Span(text.length(), end - start, emphasis));
            }
            text.append(value, start, end);
        }
    }
}
