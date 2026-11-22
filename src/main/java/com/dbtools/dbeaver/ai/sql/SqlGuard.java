package com.dbtools.dbeaver.ai.sql;

import java.util.Locale;
import java.util.Set;

/**
 * Классифицирует текст, который вернула модель. Нужен, чтобы DDL/DML нельзя было
 * вставить «в один клик»: даже если модель поддалась инъекции в комментарии к таблице,
 * пользователь увидит предупреждение и подтвердит действие отдельно.
 */
public final class SqlGuard {

    public enum Kind { READ, DML, DDL, UNKNOWN }

    private static final Set<String> READ = Set.of(
        "SELECT", "WITH", "SHOW", "DESCRIBE", "DESC", "EXPLAIN", "VALUES", "TABLE");

    private static final Set<String> DML = Set.of(
        "INSERT", "UPDATE", "DELETE", "MERGE", "UPSERT", "TRUNCATE");

    private static final Set<String> DDL = Set.of(
        "CREATE", "ALTER", "DROP", "RENAME", "COMMENT", "GRANT", "REVOKE",
        "EXEC", "EXECUTE", "CALL", "DECLARE", "SET");

    private SqlGuard() {
    }

    public static Kind classify(String sql) {
        String first = firstKeyword(sql);
        if (first == null) {
            return Kind.UNKNOWN;
        }
        if (READ.contains(first)) {
            return Kind.READ;
        }
        if (DDL.contains(first)) {
            return Kind.DDL;
        }
        if (DML.contains(first)) {
            return Kind.DML;
        }
        return Kind.UNKNOWN;
    }

    /** true, если текст требует отдельного подтверждения пользователя. */
    public static boolean requiresConfirmation(String sql) {
        return classify(sql) != Kind.READ;
    }

    /** Первое ключевое слово, с пропуском комментариев и скобок. */
    static String firstKeyword(String sql) {
        if (sql == null) {
            return null;
        }
        int i = 0;
        int length = sql.length();
        while (i < length) {
            char c = sql.charAt(i);
            if (Character.isWhitespace(c) || c == '(' || c == ';') {
                i++;
            } else if (c == '-' && i + 1 < length && sql.charAt(i + 1) == '-') {
                while (i < length && sql.charAt(i) != '\n') {
                    i++;
                }
            } else if (c == '/' && i + 1 < length && sql.charAt(i + 1) == '*') {
                i += 2;
                while (i + 1 < length && !(sql.charAt(i) == '*' && sql.charAt(i + 1) == '/')) {
                    i++;
                }
                i += 2;
            } else if (Character.isLetter(c)) {
                int start = i;
                while (i < length && Character.isLetter(sql.charAt(i))) {
                    i++;
                }
                return sql.substring(start, i).toUpperCase(Locale.ROOT);
            } else {
                return null;
            }
        }
        return null;
    }
}
