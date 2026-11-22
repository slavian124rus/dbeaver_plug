package com.dbtools.dbeaver.ai.update;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import com.dbtools.dbeaver.ai.json.MiniJson;

/**
 * Проверка обновлений по манифесту latest.json в сетевой папке (или локальном каталоге).
 * Плагин только СООБЩАЕТ о новой версии: скачивание и подмену jar делает update.ps1,
 * потому что заменить загруженный бандл на ходу нельзя.
 */
public final class UpdateChecker {

    public static final String MANIFEST_NAME = "latest.json";

    private UpdateChecker() {
    }

    public static final class Result {

        private final boolean newer;
        private final String latestVersion;
        private final String notes;
        private final String message;

        Result(boolean newer, String latestVersion, String notes, String message) {
            this.newer = newer;
            this.latestVersion = latestVersion;
            this.notes = notes;
            this.message = message;
        }

        public boolean isNewer() {
            return newer;
        }

        public String getLatestVersion() {
            return latestVersion;
        }

        public String getNotes() {
            return notes;
        }

        public String getMessage() {
            return message;
        }
    }

    /**
     * @param currentVersion версия установленного бандла
     * @param feed           путь к папке с latest.json (UNC или локальный) либо сам файл
     */
    public static Result check(String currentVersion, String feed) {
        if (feed == null || feed.isBlank()) {
            return new Result(false, null, null,
                "Источник обновлений не задан (Preferences -> AI Assistant).");
        }
        Path manifest = resolveManifest(feed);
        if (manifest == null) {
            return new Result(false, null, null,
                "Манифест обновлений не найден: " + feed);
        }
        String json;
        try {
            json = Files.readString(manifest, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return new Result(false, null, null,
                "Не удалось прочитать " + manifest + ": " + e.getMessage());
        }
        // BOM недопустим в JSON и легко появляется при сохранении из PowerShell/Блокнота
        json = stripBom(json);
        String version = MiniJson.stringAt(safeParse(json), "version");
        if (version == null || version.isBlank()) {
            return new Result(false, null, null,
                "В манифесте нет поля version: " + manifest);
        }
        String notes = MiniJson.stringAt(safeParse(json), "notes");
        boolean newer = compare(version, currentVersion) > 0;
        String message = newer
            ? "Доступна версия " + version + " (установлена " + currentVersion + "). "
                + "Обновление: tools\\update.ps1" + (notes == null ? "" : " — " + notes)
            : "Обновлений нет: установлена " + currentVersion
                + ", в источнике " + version + ".";
        return new Result(newer, version, notes, message);
    }

    private static String stripBom(String text) {
        return (text != null && !text.isEmpty() && text.charAt(0) == '\uFEFF')
            ? text.substring(1) : text;
    }

    private static Object safeParse(String json) {
        try {
            return MiniJson.parse(json);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    static Path resolveManifest(String feed) {
        String trimmed = feed.trim();
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            return null; // по сети из плагина не ходим: только файловые источники
        }
        Path path;
        if (trimmed.startsWith("file:")) {
            try {
                path = Path.of(java.net.URI.create(trimmed));
            } catch (IllegalArgumentException e) {
                return null;
            }
        } else {
            path = Path.of(trimmed);
        }
        if (Files.isDirectory(path)) {
            path = path.resolve(MANIFEST_NAME);
        }
        return Files.isReadable(path) ? path : null;
    }

    /** Сравнение версий вида 1.2.10 > 1.2.9. Нечисловые части сравниваются как строки. */
    public static int compare(String left, String right) {
        String[] a = normalize(left).split("\\.");
        String[] b = normalize(right).split("\\.");
        int length = Math.max(a.length, b.length);
        for (int i = 0; i < length; i++) {
            String partA = i < a.length ? a[i] : "0";
            String partB = i < b.length ? b[i] : "0";
            int result = comparePart(partA, partB);
            if (result != 0) {
                return result;
            }
        }
        return 0;
    }

    private static int comparePart(String a, String b) {
        boolean numericA = a.matches("\\d+");
        boolean numericB = b.matches("\\d+");
        if (numericA && numericB) {
            return Long.compare(Long.parseLong(a), Long.parseLong(b));
        }
        return a.compareTo(b);
    }

    private static String normalize(String version) {
        if (version == null) {
            return "0";
        }
        String value = version.trim();
        int qualifier = value.indexOf('-');
        if (qualifier > 0) {
            value = value.substring(0, qualifier);
        }
        return value.isEmpty() ? "0" : value;
    }
}
