package com.dbtools.dbeaver.ai;

import java.time.Duration;
import java.util.function.Supplier;
import com.dbtools.dbeaver.ai.audit.AuditLog;
import com.dbtools.dbeaver.ai.net.AiClient;
import com.dbtools.dbeaver.ai.net.HttpTransport;
import com.dbtools.dbeaver.ai.policy.AiPolicy;
import com.dbtools.dbeaver.ai.policy.PolicyLoader;

/** Единственная точка доступа к политике и клиенту. Политика перечитывается по требованию. */
public final class AiService {

    private static AiService instance;

    private final AiPolicy policy;
    private final AiClient client;

    private AiService(AiPolicy policy) {
        this.policy = policy;
        int timeout = policy.getTimeoutMs() > 0 ? policy.getTimeoutMs() : 120_000;
        AuditLog audit = new AuditLog(policy.getAuditLogPath());
        Supplier<String> token = SecretStore::getApiKey;
        this.client = new AiClient(policy,
            new HttpTransport(Duration.ofSeconds(15), Duration.ofMillis(timeout)),
            audit, token);
    }

    public static synchronized AiService getInstance() {
        if (instance == null) {
            instance = new AiService(PolicyLoader.load());
        }
        return instance;
    }

    /** Сбросить кэш: следующий getInstance() перечитает файл политики. */
    public static synchronized void reload() {
        instance = null;
    }

    public AiPolicy getPolicy() {
        return policy;
    }

    public AiClient getClient() {
        return client;
    }
}
