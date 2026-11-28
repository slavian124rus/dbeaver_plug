package com.dbtools.dbeaver.ai.net;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.function.Supplier;
import com.dbtools.dbeaver.ai.audit.AuditLog;
import com.dbtools.dbeaver.ai.json.MiniJson;
import com.dbtools.dbeaver.ai.policy.AiPolicy;

/**
 * Собирает запрос, соблюдает лимиты политики, повторяет при 429/5xx, пишет аудит.
 * Ничего не выполняет в БД и не сохраняет содержимое запроса.
 */
public final class AiClient {

    private static final int MAX_RETRIES = 2;

    private final AiPolicy policy;
    private final AiTransport transport;
    private final AuditLog audit;
    private final Supplier<String> tokenSupplier;

    public AiClient(AiPolicy policy, AiTransport transport, AuditLog audit,
                    Supplier<String> tokenSupplier) {
        this.policy = policy;
        this.transport = transport;
        this.audit = audit;
        this.tokenSupplier = tokenSupplier;
    }

    public AiPolicy getPolicy() {
        return policy;
    }

    public AiClient withModel(String model) {
        return new AiClient(policy.withModel(model), transport, audit, tokenSupplier);
    }

    public String complete(String connectionName, String userContent) throws AiException {
        return complete(connectionName, policy.getSystemPrompt(), userContent);
    }

    public String complete(String connectionName, String systemPrompt, String userContent)
            throws AiException {
        java.util.List<ChatMessage> messages = new java.util.ArrayList<>();
        if (systemPrompt != null && !systemPrompt.isBlank()) {
            messages.add(ChatMessage.system(systemPrompt));
        }
        messages.add(ChatMessage.user(userContent));
        return chat(connectionName, messages);
    }

    /** Многоходовой запрос: история диалога целиком. */
    public String chat(String connectionName, java.util.List<ChatMessage> messages)
            throws AiException {
        return chat(connectionName, messages, 0);
    }

    String chat(String connectionName, java.util.List<ChatMessage> messages, int maxOutputTokens)
            throws AiException {
        if (!policy.isEnabled()) {
            throw new AiException("AI отключён: " + policy.getProblem());
        }
        if (messages == null || messages.isEmpty()) {
            throw new AiException("Пустой запрос");
        }
        String body = buildBody(messages, maxOutputTokens);
        int size = body.getBytes(StandardCharsets.UTF_8).length;
        if (size > policy.getMaxPayloadBytes()) {
            throw new AiException("Запрос превышает лимит политики: " + size
                + " > " + policy.getMaxPayloadBytes() + " байт. Сократите контекст.");
        }

        String token = tokenSupplier == null ? null : tokenSupplier.get();
        long started = System.nanoTime();
        int status = -1;
        try {
            AiTransport.Response response = sendWithRetry(body, token);
            status = response.status();
            if (status != 200) {
                throw new AiException(AiResponses.errorMessage(status, response.body()));
            }
            String content = AiResponses.content(response.body());
            if (content == null || content.isBlank()) {
                throw new AiException("В ответе нет choices[0].message.content");
            }
            return content;
        } finally {
            long durationMs = (System.nanoTime() - started) / 1_000_000L;
            audit.record(System.getProperty("user.name"), connectionName, "chat",
                body.length(), AuditLog.sha256(body), status, durationMs);
        }
    }

    private String buildBody(java.util.List<ChatMessage> messages, int maxOutputTokens) {
        StringBuilder sb = new StringBuilder(1024);
        sb.append("{\"model\":").append(MiniJson.quote(policy.getModel()));
        if (maxOutputTokens > 0) {
            sb.append(",\"max_tokens\":").append(maxOutputTokens);
        }
        sb.append(",\"temperature\":0,\"stream\":false,\"messages\":[");
        boolean first = true;
        for (ChatMessage message : messages) {
            if (!first) {
                sb.append(',');
            }
            first = false;
            sb.append("{\"role\":").append(MiniJson.quote(message.getRole()))
              .append(",\"content\":").append(MiniJson.quote(message.getContent()))
              .append('}');
        }
        sb.append("]}");
        return sb.toString();
    }

    private AiTransport.Response sendWithRetry(String body, String token) throws AiException {
        IOException lastError = null;
        for (int attempt = 0; attempt <= MAX_RETRIES; attempt++) {
            if (attempt > 0) {
                pause(500L * attempt * attempt);
            }
            try {
                AiTransport.Response response = transport.send(policy.getEndpoint(), body, token);
                if (!isRetryable(response.status()) || attempt == MAX_RETRIES) {
                    return response;
                }
            } catch (IOException e) {
                lastError = e;
                if (attempt == MAX_RETRIES) {
                    break;
                }
            }
        }
        throw new AiException("LLM недоступен: "
            + (lastError == null ? "исчерпаны повторы" : lastError.getMessage()), lastError);
    }

    private static boolean isRetryable(int status) {
        return status == 429 || status == 500 || status == 502
            || status == 503 || status == 504;
    }

    private static void pause(long millis) throws AiException {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AiException("Ожидание повтора прервано", e);
        }
    }
}
