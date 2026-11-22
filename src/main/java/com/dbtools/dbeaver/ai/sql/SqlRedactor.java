package com.dbtools.dbeaver.ai.sql;

/**
 * Маскирует значения в SQL до отправки в модель: строковые литералы -> '',
 * длинные числа -> ?. Идентификаторы, ключевые слова и типы не меняются.
 * Задача — не дать уйти в модель реальным ИНН, суммам, ФИО, датам.
 */
public final class SqlRedactor {

    /** Числа короче порога считаются синтаксисом (decimal(18,2)), а не данными. */
    private static final int MIN_DIGITS_TO_MASK = 3;

    private SqlRedactor() {
    }

    public static String mask(String sql) {
        if (sql == null) {
            return null;
        }
        StringBuilder out = new StringBuilder(sql.length());
        int i = 0;
        int length = sql.length();
        while (i < length) {
            char c = sql.charAt(i);
            if (c == '\'') {
                out.append("''");
                i = skipStringLiteral(sql, i);
            } else if (Character.isDigit(c) && !isIdentifierPart(previous(sql, i))) {
                int start = i;
                int digits = 0;
                while (i < length
                        && (Character.isDigit(sql.charAt(i)) || sql.charAt(i) == '.')) {
                    if (Character.isDigit(sql.charAt(i))) {
                        digits++;
                    }
                    i++;
                }
                if (digits >= MIN_DIGITS_TO_MASK) {
                    out.append('?');
                } else {
                    out.append(sql, start, i);
                }
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    private static int skipStringLiteral(String sql, int start) {
        int i = start + 1;
        while (i < sql.length()) {
            if (sql.charAt(i) == '\'') {
                if (i + 1 < sql.length() && sql.charAt(i + 1) == '\'') {
                    i += 2; // экранированная кавычка внутри литерала
                    continue;
                }
                return i + 1;
            }
            i++;
        }
        return i; // незакрытый литерал — не падаем
    }

    private static char previous(String sql, int index) {
        return index == 0 ? ' ' : sql.charAt(index - 1);
    }

    private static boolean isIdentifierPart(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '$' || c == '#';
    }
}
