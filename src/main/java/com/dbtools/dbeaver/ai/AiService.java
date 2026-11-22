package com.dbtools.dbeaver.ai;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Properties;
import java.util.function.Supplier;
import com.dbtools.dbeaver.ai.audit.AuditLog;
import com.dbtools.dbeaver.ai.net.AiClient;
import com.dbtools.dbeaver.ai.net.HttpTransport;
import com.dbtools.dbeaver.ai.policy.AiPolicy;
import com.dbtools.dbeaver.ai.policy.PolicyLoader;
import com.dbtools.dbeaver.ai.prefs.AiSettings;
import com.dbtools.dbeaver.ai.prefs.PolicyResolver;

/** Единственная точка доступа к настройкам, политике и клиенту. */
public final class AiService {

    private static AiService instance;

    private final AiSettings settings;
    private final PolicyResolver.Resolution resolution;
    private final AiClient client;

    private AiService(AiSettings settings, PolicyResolver.Resolution resolution) {
        this.settings = settings;
        this.resolution = resolution;
        AiPolicy policy = resolution.policy();
        int timeout = policy.getTimeoutMs() > 0 ? policy.getTimeoutMs() : 120_000;
        AuditLog audit = new AuditLog(policy.getAuditLogPath());
        Supplier<String> token = SecretStore::getApiKey;
        this.client = new AiClient(policy,
            new HttpTransport(Duration.ofSeconds(15), Duration.ofMillis(timeout)),
            audit, token);
    }

    public static synchronized AiService getInstance() {
        if (instance == null) {
            instance = build();
        }
        return instance;
    }

    private static AiService build() {
        AiSettings settings = AiSettings.load();
        Path policyPath = PolicyLoader.resolve();
        Properties fileProps = new Properties();
        if (policyPath != null) {
            try (Reader reader = Files.newBufferedReader(policyPath, StandardCharsets.UTF_8)) {
                fileProps.load(reader);
            } catch (IOException e) {
                // политика нечитаема — работаем на настройках пользователя
            }
        }
        return new AiService(settings, PolicyResolver.resolve(settings, fileProps, policyPath));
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
}

