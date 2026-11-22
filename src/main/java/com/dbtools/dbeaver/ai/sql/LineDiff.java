package com.dbtools.dbeaver.ai.sql;

import java.util.ArrayList;
import java.util.List;

/**
 * Построчный diff (LCS) без сторонних библиотек.
 * Нужен для окна «до/после» при правке выделенного фрагмента.
 */
public final class LineDiff {

    public enum Op { SAME, ADDED, REMOVED }

    /** Одна строка результата: операция и текст. */
    public static final class Line {

        private final Op op;
        private final String text;

        Line(Op op, String text) {
            this.op = op;
            this.text = text;
        }

        public Op getOp() {
            return op;
        }

        public String getText() {
            return text;
        }
    }

    /** Защита от квадратичной деградации на гигантских файлах. */
    private static final int MAX_LINES = 3000;

    private LineDiff() {
    }

    public static List<Line> diff(String before, String after) {
        List<String> a = split(before);
        List<String> b = split(after);
        if (a.size() > MAX_LINES || b.size() > MAX_LINES) {
            return fallback(a, b);
        }

        int[][] lcs = new int[a.size() + 1][b.size() + 1];
        for (int i = a.size() - 1; i >= 0; i--) {
            for (int j = b.size() - 1; j >= 0; j--) {
                lcs[i][j] = a.get(i).equals(b.get(j))
                    ? lcs[i + 1][j + 1] + 1
                    : Math.max(lcs[i + 1][j], lcs[i][j + 1]);
            }
        }

        List<Line> result = new ArrayList<>();
        int i = 0;
        int j = 0;
        while (i < a.size() && j < b.size()) {
            if (a.get(i).equals(b.get(j))) {
                result.add(new Line(Op.SAME, a.get(i)));
                i++;
                j++;
            } else if (lcs[i + 1][j] >= lcs[i][j + 1]) {
                result.add(new Line(Op.REMOVED, a.get(i)));
                i++;
            } else {
                result.add(new Line(Op.ADDED, b.get(j)));
                j++;
            }
        }
        while (i < a.size()) {
            result.add(new Line(Op.REMOVED, a.get(i)));
            i++;
        }
        while (j < b.size()) {
            result.add(new Line(Op.ADDED, b.get(j)));
            j++;
        }
        return result;
    }

    public static int count(List<Line> lines, Op op) {
        int total = 0;
        for (Line line : lines) {
            if (line.getOp() == op) {
                total++;
            }
        }
        return total;
    }

    /** Текст для окна «до/после»: изменения помечены префиксами. */
    public static String render(List<Line> lines) {
        StringBuilder sb = new StringBuilder();
        for (Line line : lines) {
            switch (line.getOp()) {
                case ADDED:
                    sb.append("+ ");
                    break;
                case REMOVED:
                    sb.append("- ");
                    break;
                default:
                    sb.append("  ");
                    break;
            }
            sb.append(line.getText()).append('\n');
        }
        return sb.toString();
    }

    private static List<String> split(String text) {
        List<String> lines = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return lines;
        }
        for (String line : text.split("\n", -1)) {
            lines.add(line.endsWith("\r") ? line.substring(0, line.length() - 1) : line);
        }
        // последний перевод строки не создаёт «пустую строку»
        if (!lines.isEmpty() && lines.get(lines.size() - 1).isEmpty()) {
            lines.remove(lines.size() - 1);
        }
        return lines;
    }

    private static List<Line> fallback(List<String> a, List<String> b) {
        List<Line> result = new ArrayList<>();
        for (String line : a) {
            result.add(new Line(Op.REMOVED, line));
        }
        for (String line : b) {
            result.add(new Line(Op.ADDED, line));
        }
        return result;
    }
}
