package com.dbtools.dbeaver.ai.prefs;

import java.net.URI;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import com.dbtools.dbeaver.ai.policy.AiPolicy;
import com.dbtools.dbeaver.ai.policy.Endpoints;

/**
 * Собирает действующую политику из двух источников:
 *  1) файл политики администратора (может заблокировать настройки: ai.lock.settings=true);
 *  2) пользовательские настройки из Preferences (endpoint, модель, флаги).
 *
 * Правила: при блокировке файл политики выигрывает целиком; без блокировки значения
 * из настроек перекрывают файл, но проверки https/allowlist остаются обязательными.
 */
public final class PolicyResolver {

    private PolicyResolver() {
    }

    /** Результат: политика + признак блокировки + разрешена ли отправка схемы. */
    public static final class Resolution {

        private final AiPolicy policy;
        private final boolean locked;
        private final boolean sendSchema;
        private final boolean allowAutoApproval;
        private final boolean removeSqlComments;
        private final String sensitiveTerms;
        private final String source;
        private final int contextTokens;

        Resolution(AiPolicy policy, boolean locked, boolean sendSchema, boolean allowAutoApproval,
                   boolean removeSqlComments, String sensitiveTerms, String source, int contextTokens) {
            this.policy = policy;
            this.locked = locked;
            this.sendSchema = sendSchema;
            this.allowAutoApproval = allowAutoApproval;
            this.removeSqlComments = removeSqlComments;
            this.sensitiveTerms = sensitiveTerms;
            this.source = source;
            this.contextTokens = contextTokens;
        }

        public AiPolicy policy() {
            return policy;
        }

        public boolean isLocked() {
            return locked;
        }

        public boolean isSendSchema() {
            return sendSchema;
        }

        public boolean allowsAutoApproval() {
            return allowAutoApproval;
        }

        public String sensitiveTerms() {
            return sensitiveTerms;
        }

        public boolean removesSqlComments() {
            return removeSqlComments;
        }

        public String source() {
            return source;
        }

        public int contextTokens() {
            return contextTokens;
        }
    }

    public static Resolution resolve(AiSettings settings, Properties fileProps,
                                     Path policyPath) {
        AiSettings s = settings == null ? new AiSettings() : settings;
        Properties p = fileProps == null ? new Properties() : fileProps;
        boolean locked = bool(p, "ai.lock.settings", false);
        int contextTokens = locked
            ? AiSettings.normalizeContextTokens(num(p, "ai.context.tokens", AiSettings.DEFAULT_CONTEXT_TOKENS))
            : s.getContextTokens();

        String endpoint = locked
            ? text(p.getProperty("ai.endpoint"))
            : firstNonBlank(s.getEndpoint(), text(p.getProperty("ai.endpoint")));
        endpoint = Endpoints.normalize(endpoint);
        String model = locked
            ? text(p.getProperty("ai.model"))
            : firstNonBlank(s.getModel(), text(p.getProperty("ai.model")));

        Set<String> hosts = new LinkedHashSet<>();
        for (String host : text(p.getProperty("ai.allowed.hosts", "")).split(",")) {
            String h = host.trim().toLowerCase();
            if (!h.isEmpty()) {
                hosts.add(h);
            }
        }
        String endpointHost = hostOf(endpoint);
        if (endpointHost != null) {
            hosts.add(endpointHost);
        }

        boolean insecureLoopback = locked
            ? bool(p, "ai.allow.insecure.loopback", false) : s.isAllowInsecureLoopback();
        boolean sendSchema = bool(p, "ai.send.schema", true) && (locked || s.isSendSchema());
        boolean allowAutoApproval = sendSchema && bool(p, "ai.allow.auto.approve", true);
        boolean removeSqlComments = locked ? bool(p, "ai.remove.sql.comments", true) : s.isRemoveSqlComments();
        String sensitiveTerms = p.getProperty("ai.redact.terms", "")
            + (locked ? "" : "\n" + s.getSensitiveTerms());

        int timeout = locked ? num(p, "ai.timeout.ms", 120_000) : s.getTimeoutMs();
        String systemPrompt = locked
            ? text(p.getProperty("ai.system.prompt"))
            : firstNonBlank(s.getSystemPrompt(), text(p.getProperty("ai.system.prompt")));

        AiPolicy policy = AiPolicy.of(
            endpoint,
            model,
            hosts,
            timeout,
            num(p, "ai.max.payload.bytes", locked ? 262_144 : 4_194_304),
            num(p, "ai.max.context.chars", 12_000),
            true,
            false,
            auditPath(p),
            systemPrompt,
            insecureLoopback);

        List<String> problems = policy.validate();
        if (!problems.isEmpty()) {
            String hint = (endpoint == null || endpoint.isBlank())
                ? " Укажите адрес API и модель: Window -> Preferences -> AI Assistant."
                : "";
            return new Resolution(AiPolicy.disabled(String.join("; ", problems) + hint),
                locked, sendSchema, allowAutoApproval, removeSqlComments, sensitiveTerms,
                describe(policyPath, locked), contextTokens);
        }
        return new Resolution(policy, locked, sendSchema, allowAutoApproval, removeSqlComments, sensitiveTerms,
            describe(policyPath, locked), contextTokens);
    }

    private static String describe(Path policyPath, boolean locked) {
        String base = policyPath == null
            ? "настройки пользователя (файл политики не найден)"
            : "файл политики: " + policyPath;
        return locked ? base + " [заблокировано администратором]" : base;
    }

    /** Журнал аудита: из файла политики, иначе рядом с настройками пользователя. */
    private static String auditPath(Properties p) {
        String value = text(p.getProperty("ai.audit.log"));
        if (value != null && !value.isBlank()) {
            return value;
        }
        Path settingsPath = AiSettings.defaultPath();
        Path parent = settingsPath.getParent();
        return (parent == null ? settingsPath : parent.resolve("audit.log")).toString();
    }

    static String hostOf(String endpoint) {
        if (endpoint == null || endpoint.isBlank()) {
            return null;
        }
        try {
            String host = URI.create(endpoint).getHost();
            return host == null ? null : host.toLowerCase();
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String firstNonBlank(String first, String second) {
        if (first != null && !first.isBlank()) {
            return first;
        }
        return second;
    }

    private static String text(String value) {
        return value == null ? null : value.trim();
    }

    private static int num(Properties p, String key, int fallback) {
        String raw = p.getProperty(key);
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static boolean bool(Properties p, String key, boolean fallback) {
        String raw = p.getProperty(key);
        return (raw == null || raw.isBlank()) ? fallback : Boolean.parseBoolean(raw.trim());
    }
}
