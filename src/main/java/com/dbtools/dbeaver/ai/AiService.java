package com.dbtools.dbeaver.ai;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Properties;
import java.util.function.Supplier;
import com.dbtools.dbeaver.ai.audit.AuditLog;
import com.dbtools.dbeaver.ai.net.AiClient;
import com.dbtools.dbeaver.ai.net.HttpTransport;
import com.dbtools.dbeaver.ai.policy.AiPolicy;
import com.dbtools.dbeaver.ai.policy.PolicyLoader;
import com.dbtools.dbeaver.ai.prefs.AiSettings;
import com.dbtools.dbeaver.ai.prefs.AgentCatalog;
import com.dbtools.dbeaver.ai.prefs.ModelProfile;
import com.dbtools.dbeaver.ai.prefs.PolicyResolver;
import com.dbtools.dbeaver.ai.sql.SqlRedactor;

/** Единственная точка доступа к настройкам, политике и клиенту. */
public final class AiService {

    private static AiService instance;

    private final AiSettings settings;
    private final PolicyResolver.Resolution resolution;
    private final AiClient client;

    private AiService(AiSettings settings, PolicyResolver.Resolution resolution, Supplier<String> token) {
        this.settings = settings;
        this.resolution = resolution;
        AiPolicy policy = resolution.policy();
        int timeout = policy.getTimeoutMs() > 0 ? policy.getTimeoutMs() : 120_000;
        AuditLog audit = new AuditLog(policy.getAuditLogPath());
        this.client = new AiClient(policy,
            new HttpTransport(Duration.ofSeconds(15), Duration.ofMillis(timeout)),
            audit, token);
    }

    public static synchronized AiService getInstance() {
        if (instance == null) {
            instance = build(AiSettings.load(), SecretStore::getApiKey);
        }
        return instance;
    }

    public static AiService preview(AiSettings settings, String enteredKey) {
        return build(settings, enteredKey.isBlank() ? SecretStore::getApiKey : () -> enteredKey);
    }

    private static AiService build(AiSettings settings, Supplier<String> token) {
        return new AiService(settings, resolve(settings), token);
    }

    public static PolicyResolver.Resolution resolve(AiSettings settings) {
        Path policyPath = PolicyLoader.resolve();
        Properties fileProps = new Properties();
        if (policyPath != null) {
            try (Reader reader = Files.newBufferedReader(policyPath, StandardCharsets.UTF_8)) {
                fileProps.load(reader);
            } catch (IOException e) {
                // политика нечитаема — работаем на настройках пользователя
            }
        }
        return PolicyResolver.resolve(settings, fileProps, policyPath);
    }

    /** Сбросить кэш: следующий getInstance() перечитает настройки и файл политики. */
    public static synchronized void reload() {
        instance = null;
    }

    public AiPolicy getPolicy() {
        return resolution.policy();
    }

    public AiClient getClient() {
        return client;
    }

    public List<ModelProfile> models() {
        return isSettingsLocked() ? List.of() : settings.getModels();
    }

    public ModelProfile model(String id) {
        return models().stream().filter(profile -> profile.id().equals(id)).findFirst().orElse(null);
    }

    public AiClient clientFor(String profileId) {
        ModelProfile profile = model(profileId);
        return profile == null ? client : client.withModel(profile.model());
    }

    public int contextTokens(String profileId) {
        ModelProfile profile = model(profileId);
        return profile == null ? resolution.contextTokens() : profile.contextTokens();
    }

    public AiSettings getSettings() {
        return settings;
    }

    public PolicyResolver.Resolution getResolution() {
        return resolution;
    }

    /** Отправлять ли метаданные схемы (имена таблиц и колонок, без данных). */
    public boolean isSendSchema() {
        return resolution.isSendSchema();
    }

    public boolean isSettingsLocked() {
        return resolution.isLocked();
    }

    public SqlRedactor redactor() {
        return new SqlRedactor(resolution.sensitiveTerms(), resolution.removesSqlComments());
    }

    public AgentCatalog agents() {
        return isSettingsLocked() ? AgentCatalog.EMPTY : settings.getAgents();
    }
}

