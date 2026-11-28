package com.dbtools.dbeaver.ai.policy;

import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Неизменяемая политика использования AI. Задаётся администратором, из UI не редактируется.
 * Если политика невалидна — плагин обязан работать в режиме disabled (никаких сетевых вызовов).
 */
public final class AiPolicy {

    private final String endpoint;
    private final String model;
    private final Set<String> allowedHosts;
    private final int timeoutMs;
    private final int maxPayloadBytes;
    private final int maxContextChars;
    private final boolean maskLiterals;
    private final boolean allowDataSamples;
    private final String auditLogPath;
    private final String systemPrompt;
    private final String problem;
    private final boolean allowInsecureLoopback;

    private AiPolicy(String endpoint, String model, Set<String> allowedHosts, int timeoutMs,
                     int maxPayloadBytes, int maxContextChars, boolean maskLiterals,
                     boolean allowDataSamples, String auditLogPath, String systemPrompt,
                     String problem, boolean allowInsecureLoopback) {
        this.endpoint = endpoint;
        this.model = model;
        this.allowedHosts = Collections.unmodifiableSet(new LinkedHashSet<>(allowedHosts));
        this.timeoutMs = timeoutMs;
        this.maxPayloadBytes = maxPayloadBytes;
        this.maxContextChars = maxContextChars;
        this.maskLiterals = maskLiterals;
        this.allowDataSamples = allowDataSamples;
        this.auditLogPath = auditLogPath;
        this.systemPrompt = systemPrompt;
        this.problem = problem;
        this.allowInsecureLoopback = allowInsecureLoopback;
    }

    /** Политика отсутствует или невалидна: плагин только показывает причину. */
    public static AiPolicy disabled(String problem) {
        return new AiPolicy(null, null, Collections.emptySet(), 0, 0, 0, true, false,
            null, null, problem, false);
    }

    public static AiPolicy of(String endpoint, String model, Set<String> allowedHosts,
                              int timeoutMs, int maxPayloadBytes, int maxContextChars,
                              boolean maskLiterals, boolean allowDataSamples,
                              String auditLogPath, String systemPrompt) {
        return of(endpoint, model, allowedHosts, timeoutMs, maxPayloadBytes, maxContextChars,
            maskLiterals, allowDataSamples, auditLogPath, systemPrompt, false);
    }

    public static AiPolicy of(String endpoint, String model, Set<String> allowedHosts,
                              int timeoutMs, int maxPayloadBytes, int maxContextChars,
                              boolean maskLiterals, boolean allowDataSamples,
                              String auditLogPath, String systemPrompt,
                              boolean allowInsecureLoopback) {
        return new AiPolicy(endpoint, model, allowedHosts, timeoutMs, maxPayloadBytes,
            maxContextChars, maskLiterals, allowDataSamples, auditLogPath, systemPrompt,
            null, allowInsecureLoopback);
    }

    /**
     * Проверка инвариантов. Пустой список = политика пригодна к использованию.
     */
    public List<String> validate() {
        List<String> problems = new ArrayList<>();
        if (endpoint == null || endpoint.isBlank()) {
            problems.add("не задан ai.endpoint");
            return problems;
        }
        URI uri;
        try {
            uri = URI.create(endpoint);
        } catch (IllegalArgumentException e) {
            problems.add("ai.endpoint не является URL: " + endpoint);
            return problems;
        }
        if (!"https".equalsIgnoreCase(uri.getScheme())) {
            // http допустим только для loopback и только при явном флаге в политике
            if (!("http".equalsIgnoreCase(uri.getScheme())
                    && allowInsecureLoopback && isLoopbackHost(uri.getHost()))) {
                problems.add("ai.endpoint должен быть https, получено: " + uri.getScheme());
            }
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            problems.add("ai.endpoint без host");
        } else if (!allowedHosts.contains(host.toLowerCase())) {
            problems.add("host " + host + " отсутствует в ai.allowed.hosts");
        }
        if (model == null || model.isBlank()) {
            problems.add("не задан ai.model");
        }
        if (timeoutMs < 1000) {
            problems.add("ai.timeout.ms меньше 1000");
        }
        if (maxPayloadBytes < 1024) {
            problems.add("ai.max.payload.bytes меньше 1024");
        }
        if (maxContextChars < 512) {
            problems.add("ai.max.context.chars меньше 512");
        }
        return problems;
    }

    /** true для 127.0.0.0/8, ::1 и localhost. */
    static boolean isLoopbackHost(String host) {
        if (host == null) {
            return false;
        }
        String h = host.toLowerCase();
        return "localhost".equals(h) || "::1".equals(h) || "[::1]".equals(h)
            || h.startsWith("127.");
    }

    public boolean isEnabled() {
        return problem == null && validate().isEmpty();
    }

    public String getEndpoint() {
        return endpoint;
    }

    public String getModel() {
        return model;
    }

    public AiPolicy withModel(String value) {
        return new AiPolicy(endpoint, value, allowedHosts, timeoutMs, maxPayloadBytes, maxContextChars,
            maskLiterals, allowDataSamples, auditLogPath, systemPrompt, problem, allowInsecureLoopback);
    }

    public Set<String> getAllowedHosts() {
        return allowedHosts;
    }

    public int getTimeoutMs() {
        return timeoutMs;
    }

    public int getMaxPayloadBytes() {
        return maxPayloadBytes;
    }

    public int getMaxContextChars() {
        return maxContextChars;
    }

    public boolean isMaskLiterals() {
        return maskLiterals;
    }

    public boolean isAllowDataSamples() {
        return allowDataSamples;
    }

    /** Разрешён ли http для loopback (только для локальных проверок, по умолчанию false). */
    public boolean isAllowInsecureLoopback() {
        return allowInsecureLoopback;
    }

    public String getAuditLogPath() {
        return auditLogPath;
    }

    public String getSystemPrompt() {
        return systemPrompt;
    }

    /** Причина, по которой политика отключена; null, если всё в порядке. */
    public String getProblem() {
        return problem;
    }
}
