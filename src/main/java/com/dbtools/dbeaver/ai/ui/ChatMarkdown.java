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
    private static final Pattern TABLE_DIVIDER = Pattern.compile(":?-{3,}:?");
    private static final Pattern SQL = Pattern.compile(
        "(?i)\\b(SELECT|WITH|FROM|WHERE|JOIN|LEFT|RIGHT|INNER|OUTER|ON|AS|UNION|ALL|GROUP|BY|"
        + "ORDER|LIMIT|CREATE|ALTER|FUNCTION|PROCEDURE|STABLE|IMMUTABLE|VOLATILE|RETURNS|LANGUAGE|"
        + "BEGIN|END|RETURN|CASE|WHEN|THEN|ELSE|AND|OR|IN|IS|NULL|INSERT|UPDATE|DELETE|INTO|VALUES|SET)\\b");

    public record Span(int start, int length, int emphasis) {}
    public record Line(int start, int length, int heading, boolean code, boolean caption, boolean quote) {}
    public enum Alignment { LEFT, CENTER, RIGHT }
    public record Table(int beforeLine, List<Alignment> alignments, List<List<String>> rows) {}
    public record Document(String text, List<Span> spans, List<Line> lines, List<Table> tables) {
        Document section(int from, int to) {
            int start = lines.get(from).start();
            Line last = lines.get(to - 1);
            int end = last.start() + last.length();
            return new Document(text.substring(start, end),
                spans.stream().filter(span -> span.start() >= start && span.start() < end)
                    .map(span -> new Span(span.start() - start, span.length(), span.emphasis())).toList(),
                lines.subList(from, to).stream()
                    .map(line -> new Line(line.start() - start, line.length(), line.heading(),
                        line.code(), line.caption(), line.quote())).toList(), List.of());
        }
    }

    private final StringBuilder text = new StringBuilder();
    private final List<Span> spans = new ArrayList<>();
    private final List<Line> lines = new ArrayList<>();
    private final List<Table> tables = new ArrayList<>();

    private ChatMarkdown() {}

    public static Document parse(String markdown) {
        ChatMarkdown document = new ChatMarkdown();
        String fence = "";
        boolean sql = false;
        String[] input = markdown.stripTrailing().split("\\R", -1);
        for (int i = 0; i < input.length; i++) {
            String line = input[i];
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
                int next = document.readTable(input, i);
                if (next == i) {
                    document.markdownLine(line);
                } else {
                    i = next - 1;
                }
            }
        }
        return document.result();
    }

    static Document tableCell(String value) {
        ChatMarkdown document = new ChatMarkdown();
        document.line(value, 0, false, false, false, false);
        return document.result();
    }

    private Document result() {
        return new Document(text.toString(), List.copyOf(spans), List.copyOf(lines), List.copyOf(tables));
    }

    private int readTable(String[] input, int start) {
        String first = input[start];
        if (first.startsWith("    ") || first.startsWith("\t") || first.indexOf('|') < 0) {
            return start;
        }
        List<String> header = cells(first);
        int divider = nextNonblank(input, start + 1);
        if (header.isEmpty() || divider >= input.length) {
            return start;
        }
        List<String> separators = cells(input[divider]);
        if (separators.size() != header.size()
                || separators.stream().anyMatch(cell -> !TABLE_DIVIDER.matcher(cell).matches())) {
            return start;
        }
        List<Alignment> alignments = separators.stream().map(cell -> cell.endsWith(":")
            ? (cell.startsWith(":") ? Alignment.CENTER : Alignment.RIGHT) : Alignment.LEFT).toList();
        List<List<String>> rows = new ArrayList<>();
        rows.add(header);
        int end = divider + 1;
        while (end < input.length) {
            int row = nextNonblank(input, end);
            if (row == input.length) {
                break;
            }
            List<String> values = cells(input[row]);
            if (values.isEmpty() || (row > end && (values.size() != header.size()
                    || isDividerAfter(input, row, header.size())))) {
                break;
            }
            List<String> normalized = new ArrayList<>(header.size());
            for (int col = 0; col < header.size(); col++) {
                normalized.add(col < values.size() ? values.get(col) : "");
            }
            rows.add(List.copyOf(normalized));
            end = row + 1;
        }
        tables.add(new Table(lines.size(), alignments, List.copyOf(rows)));
        return end;
    }

    private static boolean isDividerAfter(String[] input, int row, int columns) {
        int next = nextNonblank(input, row + 1);
        List<String> candidate = next < input.length ? cells(input[next]) : List.of();
        return candidate.size() == columns && candidate.stream().allMatch(s -> TABLE_DIVIDER.matcher(s).matches());
    }

    private static int nextNonblank(String[] input, int index) {
        while (index < input.length && input[index].isBlank()) {
            index++;
        }
        return index;
    }

    private static List<String> cells(String raw) {
        String line = raw.strip();
        if (line.startsWith("\\|") && line.indexOf('|', 2) >= 0) {
            line = line.substring(1);
        }
        List<String> values = new ArrayList<>();
        int start = 0;
        boolean delimiter = false;
        for (int i = 0; i < line.length();) {
            char c = line.charAt(i);
            if (c == '\\' && i + 1 < line.length()) {
                i += 2;
            } else if (c == 96) {
                int width = run(line, i, line.length(), c);
                int close = closing(line, i + width, line.length(), c, width);
                i = close < 0 ? i + width : close + width;
            } else {
                if (c == '|') {
                    delimiter = true;
                    if (i > 0) {
                        values.add(line.substring(start, i).strip());
                    }
                    start = i + 1;
                }
                i++;
            }
        }
        if (delimiter && start < line.length()) {
            values.add(line.substring(start).strip());
        }
        return List.copyOf(values);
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
            if (c == '\\' && i + 1 < end && "\\\u0060*_#{}[]()!+-.|".indexOf(value.charAt(i + 1)) >= 0) {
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
