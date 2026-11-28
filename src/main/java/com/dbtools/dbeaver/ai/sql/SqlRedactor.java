package com.dbtools.dbeaver.ai.sql;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Маскирование выполняется до обрезки контекста и до записи истории. */
public final class SqlRedactor {
    public static final String MASK = "*****";
    private static final Pattern DOLLAR = Pattern.compile("\\$(?:[a-zA-Z_][a-zA-Z_0-9]*)?\\$");
    private static final Pattern ROUTINE_BODY = Pattern.compile(
        "(?is)(?:\\b(?:CREATE|ALTER)\\s+(?:(?:OR\\s+(?:REPLACE|ALTER))\\s+)?"
        + "(?:FUNCTION|PROCEDURE)\\b[^;]*\\bAS\\s*|\\bDO\\s*)$");
    private static final Pattern BODY_LANGUAGE = Pattern.compile(
        "(?is)^\\s*(?:(?:LANGUAGE\\s+(?:SQL|PLPGSQL)\\b)|;|$)");
    private static final Pattern SQL_BODY = Pattern.compile(
        "(?is)^\\s*(?:(?:--[^\\r\\n]*(?:\\R|$)|/\\*.*?\\*/)\\s*)*"
        + "(?:SELECT|WITH|BEGIN|DECLARE|INSERT|UPDATE|DELETE|RETURN|CALL|VALUES)\\b");
    private static final Pattern UNKNOWN_BODY = Pattern.compile(
        "(?is)\\bLANGUAGE\\s+(?!(?:SQL|PLPGSQL)\\b)\\w+");
    private static final Pattern NUMBER = Pattern.compile(
        "(?<![\\p{L}\\p{N}_$#])(?:0[xX][0-9a-fA-F]+|0[bB][01]+"
        + "|(?:\\d+(?:\\.\\d+)?|\\.\\d+)(?:[eE][+-]?\\d+)?)(?![\\p{L}\\p{N}_$#])");
    private static final Pattern SENSITIVE = Pattern.compile(
        "(?iu)(?:[a-z][a-z\\d+.-]*://[^\\s'\"<>]+"
        + "|[\\w.+-]+@(?:[\\p{L}\\d-]+\\.)+[\\p{L}]{2,}"
        + "|(?<![\\w.])(?:[\\p{L}\\d](?:[\\p{L}\\d-]*[\\p{L}\\d])?\\.)+"
        + "(?:local|localhost|internal|corp|lan|test|example|com|org|net|edu|gov|io|dev|app"
        + "|ru|рф|su|uk|de|fr|cn|us|info|biz|cloud|online|site|pro|tech|ai|xyz|me|co)"
        + "(?![\\p{L}\\d_-])"
        + "|(?<!\\d)(?:\\d{1,3}\\.){3}\\d{1,3}(?!\\d)"
        + "|\\b(?:sk-[\\w-]{8,}|(?:AKIA|ASIA)[A-Z0-9]{16}|gh[pousr]_[\\w]{12,}"
        + "|eyJ[\\w-]+\\.[\\w-]+\\.[\\w-]+)"
        + "|\\b(?:[\\da-f]{8}-[\\da-f]{4}-[\\da-f]{4}-[\\da-f]{4}-[\\da-f]{12}|[\\da-f]{24,})\\b"
        + "|-----BEGIN [^-\\r\\n]*PRIVATE KEY-----[\\s\\S]*?(?:-----END [^-\\r\\n]*PRIVATE KEY-----|\\z))");
    private static final Pattern ASSIGNMENT = Pattern.compile(
        "(?iu)(\\b(?:api[_ -]?key|access[_ -]?token|auth[_ -]?token|client[_ -]?secret|"
        + "private[_ -]?key|secret|password|passwd|pwd|token|пароль|ключ(?:\\s+API)?|"
        + "(?:участок|партия|посылка|site|lot|batch|parcel)(?:[_ -]?(?:id|name|code|number|no))?)"
        + "\\b\\s*[\"']?\\s*[:=]\\s*|\\bBearer\\s+)"
        + "(\"[^\"]*(?:\"|$)|'[^']*(?:'|$)|[^\\s,;<>\\])]+)");
    private static final Pattern USER_QUOTES = Pattern.compile(
        "'(?:[^'\\r\\n]|'')*'|«[^»\\r\\n]*»|\"[^\"\\r\\n]*\"");
    private static final Pattern MARKDOWN_CODE = Pattern.compile(
        "(?m)^[ \\t]*(\\x60{3,}|~{3,})[^\\r\\n]*\\R([\\s\\S]*?)"
        + "(?:^[ \\t]*\\1(?:(?<=\\x60)\\x60+|(?<=~)~+)?[ \\t]*(?=\\R|\\z)|\\z)");
    private static final Pattern SQL_START = Pattern.compile(
        "(?is)^\\s*(?:SELECT|WITH|CREATE|ALTER|INSERT|UPDATE|DELETE|MERGE|EXEC(?:UTE)?|CALL|DECLARE)\\b");
    private final Pattern custom;
    private final boolean removeSqlComments;

    private enum ScanMode { MASK_SQL, SQL_COMMENTS, PROSE_COMMENTS }

    public SqlRedactor(String additionalTerms) {
        this(additionalTerms, false);
    }

    public SqlRedactor(String additionalTerms, boolean removeSqlComments) {
        this.removeSqlComments = removeSqlComments;
        List<String> terms = new ArrayList<>(List.of("knfmp", "chop"));
        if (additionalTerms != null) {
            for (String term : additionalTerms.split("[,\\r\\n]+")) {
                if (!term.isBlank()) {
                    terms.add(term.strip());
                }
            }
        }
        terms.sort((a, b) -> Integer.compare(b.length(), a.length()));
        custom = Pattern.compile("(?iu)(?<![\\p{L}\\d])(?:"
            + String.join("|", terms.stream().distinct().map(Pattern::quote).toList())
            + ")[\\p{L}\\p{N}_$#-]*");
    }

    public static String mask(String sql) {
        return new SqlRedactor(null).sql(sql);
    }

    public String sql(String sql) {
        return sql(sql, false);
    }

    public String sql(String sql, boolean postgresIdentifiers) {
        return sql(sql, postgresIdentifiers, false);
    }

    public String sql(String sql, boolean postgresIdentifiers, boolean mysql) {
        return sql == null ? null : selection(sql, 0, sql.length(), postgresIdentifiers, mysql);
    }

    public String selection(String sql, int offset, int length) {
        return selection(sql, offset, length, false);
    }

    public String selection(String sql, int offset, int length, boolean postgresIdentifiers) {
        return selection(sql, offset, length, postgresIdentifiers, false);
    }

    public String selection(String sql, int offset, int length, boolean postgresIdentifiers, boolean mysql) {
        if (sql == null || length <= 0 || offset < 0 || offset >= sql.length()) {
            return "";
        }
        List<Span> spans = new ArrayList<>();
        scan(sql, 0, sql.length(), true, postgresIdentifiers, mysql, ScanMode.MASK_SQL, spans);
        return render(sql, offset, Math.min(sql.length(), (int) Math.min(
            Integer.MAX_VALUE, (long) offset + length)), spans);
    }

    public String text(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        List<Span> spans = new ArrayList<>();
        sensitive(text, 0, text.length(), spans, true);
        matches(USER_QUOTES.matcher(text), 0, 1, "'" + MASK + "'", spans);
        return render(text, 0, text.length(), spans);
    }

    public String message(String value) {
        return message(value, false, false);
    }

    public String message(String value, boolean postgres, boolean mysql) {
        if (value == null || value.isBlank()) {
            return "";
        }
        if (SQL_START.matcher(value).lookingAt()
                || (removeSqlComments && SQL_START.matcher(withoutSqlComments(value, postgres, mysql)).lookingAt())) {
            return sql(value, postgres, mysql);
        }
        Matcher code = MARKDOWN_CODE.matcher(value);
        StringBuilder result = new StringBuilder();
        int pos = 0;
        while (code.find()) {
            String opening = value.substring(code.start(), code.start(2));
            boolean fencedPostgres = postgres || opening.matches("(?is).*\\b(?:postgresql|postgres|plpgsql)\\b.*");
            boolean fencedMysql = mysql || opening.matches("(?is).*\\b(?:mysql|mariadb)\\b.*");
            result.append(plainMessage(value.substring(pos, code.start()), mysql));
            result.append(text(opening)).append(sql(code.group(2), fencedPostgres, fencedMysql));
            result.append(value, code.end(2), code.end());
            pos = code.end();
        }
        return result.append(plainMessage(value.substring(pos), mysql)).toString();
    }

    public String withoutSqlComments(String sql, boolean postgres, boolean mysql) {
        return removeComments(sql, postgres, mysql, ScanMode.SQL_COMMENTS);
    }

    private String plainMessage(String value, boolean mysql) {
        return text(removeComments(value, false, mysql, ScanMode.PROSE_COMMENTS));
    }

    private String removeComments(String value, boolean postgres, boolean mysql, ScanMode mode) {
        if (!removeSqlComments || value == null || value.isEmpty()) {
            return value;
        }
        List<Span> spans = new ArrayList<>();
        scan(value, 0, value.length(), true, postgres, mysql, mode, spans);
        return render(value, 0, value.length(), spans);
    }

    /** Метаданные передаются как имена и типы, с той же фильтрацией секретов. */
    public String name(String name) {
        if (name == null) {
            return "";
        }
        List<Span> spans = new ArrayList<>();
        sensitive(name, 0, name.length(), spans, true);
        return render(name, 0, name.length(), spans).replaceAll("[\\p{Cntrl}]", " ");
    }

    private void scan(String sql, int start, int end, boolean allowBody,
                      boolean postgresIdentifiers, boolean mysql, ScanMode mode, List<Span> spans) {
        int plain = start;
        boolean mask = mode == ScanMode.MASK_SQL;
        boolean prose = mode == ScanMode.PROSE_COMMENTS;
        for (int i = start; i < end;) {
            char c = sql.charAt(i);
            char next = i + 1 < end ? sql.charAt(i + 1) : '\0';
            int stop = i;
            String replacement = MASK;
            boolean comment = false;
            boolean hashComment = c == '#' && !postgresIdentifiers
                && (prose ? mysql && !isMarkdownHeading(sql, start, i) : mysql || Character.isWhitespace(next));
            if ((c == '-' && next == '-') || hashComment) {
                comment = true;
                stop = i + 1;
                while (stop < end && sql.charAt(stop) != '\n' && sql.charAt(stop) != '\r') {
                    stop++;
                }
                replacement = removeSqlComments ? "" : "-- " + MASK;
            } else if (c == '/' && next == '*') {
                comment = true;
                stop = blockEnd(sql, i + 2, end);
                replacement = removeSqlComments ? commentGap(sql, i, stop) : "/* " + MASK + " */";
            } else if (c == '\'' || (c == '"' && !postgresIdentifiers)) {
                stop = quoteEnd(sql, start, i, end, c, prose);
                replacement = stop == i + 2 && next == c ? "" + c + c : c + MASK + c;
            } else if (c == '[' || c == 96 || c == '"') {
                char close = c == '[' ? ']' : c;
                int closing = quoteEnd(sql, start, i, end, close, prose);
                if (!mask) {
                    i = Math.max(i + 1, closing);
                    continue;
                }
                addPlain(sql, plain, i, spans);
                int insideEnd = Math.max(i + 1, closing - 1);
                if (sql.charAt(closing - 1) != close
                        || (c == '[' && !sql.substring(i + 1, insideEnd)
                            .matches("[\\p{L}_#][\\p{L}\\p{N}_$# -]*"))) {
                    spans.add(new Span(i, closing, c + MASK + close));
                } else {
                    sensitive(sql, i + 1, insideEnd, spans, true);
                }
                plain = i = closing;
                continue;
            } else if ((c == 'q' || c == 'Q') && next == '\''
                    && i + 2 < end) {
                char delimiter = sql.charAt(i + 2);
                char closing = switch (delimiter) {
                    case '[' -> ']';
                    case '{' -> '}';
                    case '(' -> ')';
                    case '<' -> '>';
                    default -> delimiter;
                };
                int finish = sql.indexOf(closing + "'", i + 3);
                stop = finish < 0 || finish >= end - 1 ? end : finish + 2;
                replacement = "'" + MASK + "'";
            } else if (c == '$' && (i == start || !identifierPart(sql.charAt(i - 1)))) {
                Matcher dollar = DOLLAR.matcher(sql).region(i, end);
                if (dollar.lookingAt()) {
                    String tag = dollar.group();
                    int finish = sql.indexOf(tag, dollar.end());
                    boolean closed = finish >= 0 && finish + tag.length() <= end;
                    if (closed && allowBody && isSqlBody(sql, start, i, dollar.end(), finish, tag)) {
                        if (mask) {
                            addPlain(sql, plain, i, spans);
                            if (!name(tag).equals(tag)) {
                                spans.add(new Span(i, dollar.end(), "$$"));
                                spans.add(new Span(finish, finish + tag.length(), "$$"));
                            }
                        }
                        scan(sql, dollar.end(), finish, false, postgresIdentifiers, mysql, mode, spans);
                        plain = i = finish + tag.length();
                        continue;
                    }
                    stop = closed ? finish + tag.length() : end;
                    replacement = "'" + MASK + "'";
                }
            }
            if (stop > i) {
                if (mask) {
                    addPlain(sql, plain, i, spans);
                }
                if (mask || comment) {
                    spans.add(new Span(i, stop, replacement));
                }
                plain = i = stop;
            } else {
                i++;
            }
        }
        if (mask) {
            addPlain(sql, plain, end, spans);
        }
    }

    private static boolean isMarkdownHeading(String text, int start, int index) {
        int end = index;
        while (end < text.length() && text.charAt(end) == '#') {
            end++;
        }
        if (end == text.length() || (text.charAt(end) != ' ' && text.charAt(end) != '\t')) {
            return false;
        }
        for (int i = index - 1; i >= start && text.charAt(i) != '\n' && text.charAt(i) != '\r'; i--) {
            if (text.charAt(i) != ' ' && text.charAt(i) != '\t') {
                return false;
            }
        }
        return true;
    }

    private static int quoteEnd(String text, int start, int index, int end, char quote, boolean prose) {
        if (prose && quote == '\'' && index > start && Character.isLetterOrDigit(text.charAt(index - 1))) {
            return index;
        }
        return quotedEnd(text, index, end, quote, prose);
    }

    private static String commentGap(String sql, int start, int end) {
        StringBuilder lines = new StringBuilder();
        for (int i = start; i < end; i++) {
            char c = sql.charAt(i);
            if (c == '\r' || c == '\n') {
                lines.append(c);
            }
        }
        return lines.length() == 0 ? " " : lines.toString();
    }

    private static boolean isSqlBody(String sql, int start, int opening, int bodyStart,
                                     int closing, String tag) {
        return ROUTINE_BODY.matcher(sql).region(start, opening).find()
            && SQL_BODY.matcher(sql).region(bodyStart, closing).lookingAt()
            && !UNKNOWN_BODY.matcher(sql).region(start, opening).find()
            && BODY_LANGUAGE.matcher(sql).region(closing + tag.length(), sql.length()).lookingAt();
    }

    private static boolean identifierPart(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '$' || c == '#';
    }

    private static int quotedEnd(String sql, int start, int end, char quote, boolean singleLine) {
        for (int i = start + 1; i < end; i++) {
            char c = sql.charAt(i);
            if (singleLine && (c == '\r' || c == '\n')) {
                return start;
            }
            if (c == '\\' && quote != ']' && i + 1 < end) {
                if (quote == sql.charAt(i + 1) && (start == 0
                        || (sql.charAt(start - 1) != 'E' && sql.charAt(start - 1) != 'e'))) {
                    // Диалект неизвестен: разные правила закрытия кавычки.
                    return singleLine ? start : end;
                }
                i++;
            } else if (c == quote) {
                if (i + 1 >= end || sql.charAt(i + 1) != quote) {
                    return i + 1;
                }
                i++;
            }
        }
        return singleLine ? start : end;
    }

    private static int blockEnd(String sql, int i, int end) {
        int depth = 1;
        while (i + 1 < end) {
            if (sql.startsWith("/*", i)) {
                depth++;
                i += 2;
            } else if (sql.startsWith("*/", i)) {
                i += 2;
                if (--depth == 0) {
                    return i;
                }
            } else {
                i++;
            }
        }
        return end;
    }

    private void addPlain(String sql, int start, int end, List<Span> spans) {
        sensitive(sql, start, end, spans, true);
        Matcher number = NUMBER.matcher(sql).region(start, end);
        while (number.find()) {
            String value = number.group();
            if (value.length() >= 3 && (value.chars().filter(Character::isDigit).count() >= 3
                    || value.matches("(?i)0[xb].+|.+e.+"))) {
                spans.add(new Span(number.start(), number.end(), MASK));
            }
        }
    }

    private void sensitive(String text, int start, int end, List<Span> spans, boolean labels) {
        matches(SENSITIVE.matcher(text).region(start, end), 0, 0, MASK, spans);
        matches(custom.matcher(text).region(start, end), 0, 0, MASK, spans);
        if (labels) {
            matches(ASSIGNMENT.matcher(text).region(start, end), 2, 0, MASK, spans);
        }
    }

    private static void matches(Matcher matcher, int group, int keepEmpty,
                                String replacement, List<Span> spans) {
        while (matcher.find()) {
            if (keepEmpty == 0 || matcher.end(group) - matcher.start(group) > 2) {
                spans.add(new Span(matcher.start(group), matcher.end(group), replacement));
            }
        }
    }

    private static String render(String text, int start, int end, List<Span> spans) {
        spans.sort((a, b) -> Integer.compare(a.start(), b.start()));
        StringBuilder masked = new StringBuilder();
        int pos = start;
        for (int i = 0; i < spans.size(); i++) {
            Span span = spans.get(i);
            int finish = span.end();
            while (i + 1 < spans.size() && spans.get(i + 1).start() < finish) {
                finish = Math.max(finish, spans.get(++i).end());
            }
            if (finish <= pos) {
                continue;
            }
            if (span.start() >= end) {
                break;
            }
            masked.append(text, pos, Math.max(pos, span.start())).append(span.replacement());
            pos = Math.min(end, finish);
        }
        return masked.append(text, pos, end).toString();
    }

    private record Span(int start, int end, String replacement) {}
}
