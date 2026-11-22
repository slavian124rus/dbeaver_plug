package com.dbtools.dbeaver.ai.policy;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;

/**
 * Ищет политику только в административных расположениях.
 * Пути, доступные на запись обычному пользователю, намеренно НЕ используются.
 */
public final class PolicyLoader {

    /** Администратор может указать путь явно через dbeaver.ini: -Ddbeaver.ai.policy=... */
    public static final String SYSTEM_PROPERTY = "dbeaver.ai.policy";
    public static final String ENV_VARIABLE = "DBS_AI_POLICY";
    public static final String FILE_NAME = "ai-policy.properties";

    private PolicyLoader() {
    }

    public static AiPolicy load() {
        Path path = resolve();
        if (path == null) {
            return AiPolicy.disabled("Файл политики не найден. Ожидаемые расположения: "
                + String.join(" | ", candidatesAsStrings()));
        }
        try {
            return parse(path);
        } catch (IOException e) {
            return AiPolicy.disabled("Не удалось прочитать политику " + path + ": " + e.getMessage());
        }
    }

    public static Path resolve() {
        String explicit = System.getProperty(SYSTEM_PROPERTY);
        if (explicit != null && !explicit.isBlank()) {
            Path p = Path.of(explicit);
            return Files.isReadable(p) ? p : null;
        }
        for (Path p : candidates()) {
            if (Files.isReadable(p)) {
                return p;
            }
        }
        return null;
    }

    public static List<Path> candidates() {
        List<Path> list = new ArrayList<>();
        String env = System.getenv(ENV_VARIABLE);
        if (env != null && !env.isBlank()) {
            list.add(Path.of(env));
        }
        String programData = System.getenv("ProgramData");
        if (programData != null && !programData.isBlank()) {
            list.add(Path.of(programData, "DBTools", "dbeaver-ai", FILE_NAME));
        }
        String appData = System.getenv("APPDATA");
        if (appData != null && !appData.isBlank()) {
            list.add(Path.of(appData, "DBTools", "dbeaver-ai", FILE_NAME));
        }
        return list;
    }

    private static List<String> candidatesAsStrings() {
        List<String> result = new ArrayList<>();
        for (Path p : candidates()) {
            result.add(p.toString());
        }
        return result;
    }

    public static AiPolicy parse(Path path) throws IOException {
        Properties props = new Properties();
        try (Reader reader = new InputStreamReader(
                Files.newInputStream(path), StandardCharsets.UTF_8)) {
            props.load(reader);
        }
        return fromProperties(props);
    }

    public static AiPolicy fromProperties(Properties props) {
        String endpoint = trim(props.getProperty("ai.endpoint"));
        String model = trim(props.getProperty("ai.model"));

        Set<String> hosts = new LinkedHashSet<>();
        for (String host : trim(props.getProperty("ai.allowed.hosts", "")).split(",")) {
            String h = host.trim().toLowerCase();
            if (!h.isEmpty()) {
                hosts.add(h);
            }
        }

        AiPolicy policy = AiPolicy.of(
            endpoint,
            model,
            hosts,
            intOf(props, "ai.timeout.ms", 120_000),
            intOf(props, "ai.max.payload.bytes", 262_144),
            intOf(props, "ai.max.context.chars", 12_000),
            boolOf(props, "ai.mask.literals", true),
            boolOf(props, "ai.allow.data.samples", false),
            trim(props.getProperty("ai.audit.log")),
            trim(props.getProperty("ai.system.prompt")),
            boolOf(props, "ai.allow.insecure.loopback", false));

        List<String> problems = policy.validate();
        if (!problems.isEmpty()) {
            return AiPolicy.disabled(String.join("; ", problems));
        }
        return policy;
    }

    private static String trim(String value) {
        return value == null ? null : value.trim();
    }

    private static int intOf(Properties props, String key, int fallback) {
        String raw = props.getProperty(key);
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            return -1; // провалит валидацию, а не подставит значение молча
        }
    }

    private static boolean boolOf(Properties props, String key, boolean fallback) {
        String raw = props.getProperty(key);
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        return Boolean.parseBoolean(raw.trim());
    }
}
