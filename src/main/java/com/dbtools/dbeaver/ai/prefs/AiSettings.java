package com.dbtools.dbeaver.ai.prefs;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Properties;

/**
 * Пользовательские настройки плагина (endpoint, модель, лимиты, флаги).
 * Хранятся в обычном properties-файле, чтобы их можно было прочитать глазами и проверить в ИБ.
 * Администратор может заблокировать их файлом политики (ai.lock.settings=true).
 */
public final class AiSettings {

    public static final String SYSTEM_PROPERTY = "dbeaver.ai.settings";
    public static final String FILE_NAME = "settings.properties";
    public static final int MIN_CONTEXT_TOKENS = 2_048;
    public static final int DEFAULT_CONTEXT_TOKENS = 128_000;
    public static final int MAX_CONTEXT_TOKENS = 256_000;

    private String endpoint = "";
    private String model = "";
    private int contextTokens = DEFAULT_CONTEXT_TOKENS;
    private List<ModelProfile> models = List.of();
    private int timeoutMs = 120_000;
    private boolean maskLiterals = true;
    private boolean removeSqlComments = true;
    private boolean sendSchema = true;
    private boolean allowInsecureLoopback;
    private String systemPrompt = "";
    private String updateFeed = "";
    private int chatMaxTurns;
    private String sensitiveTerms = "";
    private AgentCatalog agents = BuiltInAgents.CATALOG;

    public static Path defaultPath() {
        String explicit = System.getProperty(SYSTEM_PROPERTY);
        if (explicit != null && !explicit.isBlank()) {
            return Path.of(explicit);
        }
        String appData = System.getenv("APPDATA");
        if (appData == null || appData.isBlank()) {
            return Path.of(System.getProperty("user.home"), ".dbtools-dbeaver-ai", FILE_NAME);
        }
        return Path.of(appData, "DBTools", "dbeaver-ai", FILE_NAME);
    }

    public static AiSettings load() {
        return load(defaultPath());
    }

    public static AiSettings load(Path path) {
        AiSettings settings = new AiSettings();
        if (path == null || !Files.isReadable(path)) {
            return settings;
        }
        Properties props = new Properties();
        try (Reader reader = new InputStreamReader(
                Files.newInputStream(path), StandardCharsets.UTF_8)) {
            props.load(reader);
        } catch (IOException e) {
            return settings;
        }
        settings.endpoint = text(props, "endpoint", settings.endpoint);
        settings.model = text(props, "model", settings.model);
        settings.setContextTokens(number(props, "contextTokens", DEFAULT_CONTEXT_TOKENS));
        settings.models = ModelProfile.decode(props.getProperty("models"));
        settings.timeoutMs = number(props, "timeoutMs", settings.timeoutMs);
        settings.maskLiterals = flag(props, "maskLiterals", settings.maskLiterals);
        settings.removeSqlComments = flag(props, "removeSqlComments", settings.removeSqlComments);
        settings.sendSchema = flag(props, "sendSchema", settings.sendSchema);
        settings.allowInsecureLoopback =
            flag(props, "allowInsecureLoopback", settings.allowInsecureLoopback);
        settings.systemPrompt = text(props, "systemPrompt", settings.systemPrompt);
        settings.updateFeed = text(props, "updateFeed", settings.updateFeed);
        settings.chatMaxTurns = number(props, "chatMaxTurns", settings.chatMaxTurns);
        settings.sensitiveTerms = text(props, "sensitiveTerms", settings.sensitiveTerms);
        if (props.containsKey("agents")) {
            AgentCatalog saved = AgentCatalog.decode(props.getProperty("agents"));
            if (!flag(props, "agentPresetsConfigured", false)) {
                var merged = new java.util.ArrayList<>(saved.agents());
                merged.addAll(BuiltInAgents.CATALOG.agents());
                saved = new AgentCatalog(merged, saved.skills());
            }
            settings.agents = saved;
        }
        return settings;
    }

    /** Атомарная запись: сначала во временный файл, затем подмена. */
    public void save() throws IOException {
        save(defaultPath());
    }

    public void save(Path path) throws IOException {
        Properties props = new Properties();
        props.setProperty("endpoint", nullSafe(endpoint));
        props.setProperty("model", nullSafe(model));
        props.setProperty("contextTokens", Integer.toString(contextTokens));
        props.setProperty("models", ModelProfile.encode(models));
        props.setProperty("timeoutMs", Integer.toString(timeoutMs));
        props.setProperty("maskLiterals", Boolean.toString(maskLiterals));
        props.setProperty("removeSqlComments", Boolean.toString(removeSqlComments));
        props.setProperty("sendSchema", Boolean.toString(sendSchema));
        props.setProperty("allowInsecureLoopback", Boolean.toString(allowInsecureLoopback));
        props.setProperty("systemPrompt", nullSafe(systemPrompt));
        props.setProperty("updateFeed", nullSafe(updateFeed));
        props.setProperty("chatMaxTurns", Integer.toString(chatMaxTurns));
        props.setProperty("sensitiveTerms", sensitiveTerms);
        props.setProperty("agents", agents.encode());
        props.setProperty("agentPresetsConfigured", "true");

        Path parent = path.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path temp = path.resolveSibling(path.getFileName() + ".tmp");
        try (Writer writer = Files.newBufferedWriter(temp, StandardCharsets.UTF_8)) {
            props.store(writer, "DBTools AI Assistant for DBeaver");
        }
        Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING);
    }

    private static String text(Properties props, String key, String fallback) {
        String value = props.getProperty(key);
        return value == null ? fallback : value.trim();
    }

    private static int number(Properties props, String key, int fallback) {
        String value = props.getProperty(key);
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static boolean flag(Properties props, String key, boolean fallback) {
        String value = props.getProperty(key);
        return (value == null || value.isBlank()) ? fallback : Boolean.parseBoolean(value.trim());
    }

    private static String nullSafe(String value) {
        return value == null ? "" : value;
    }

    public String getEndpoint() {
        return endpoint;
    }

    public void setEndpoint(String endpoint) {
        this.endpoint = nullSafe(endpoint).trim();
    }

    public String getModel() {
        return model;
    }

    public void setModel(String model) {
        this.model = nullSafe(model).trim();
    }

    public int getContextTokens() {
        return contextTokens;
    }

    public void setContextTokens(int value) {
        contextTokens = normalizeContextTokens(value);
    }

    static int normalizeContextTokens(int value) {
        return Math.max(MIN_CONTEXT_TOKENS, Math.min(MAX_CONTEXT_TOKENS, value));
    }

    public List<ModelProfile> getModels() {
        return models;
    }

    public void setModels(List<ModelProfile> value) {
        models = List.copyOf(value);
    }

    public int getTimeoutMs() {
        return timeoutMs;
    }

    public void setTimeoutMs(int timeoutMs) {
        this.timeoutMs = timeoutMs;
    }

    public boolean isMaskLiterals() {
        return maskLiterals;
    }

    public void setMaskLiterals(boolean maskLiterals) {
        this.maskLiterals = maskLiterals;
    }

    public boolean isRemoveSqlComments() {
        return removeSqlComments;
    }

    public void setRemoveSqlComments(boolean value) {
        removeSqlComments = value;
    }

    public boolean isSendSchema() {
        return sendSchema;
    }

    public void setSendSchema(boolean sendSchema) {
        this.sendSchema = sendSchema;
    }

    public boolean isAllowInsecureLoopback() {
        return allowInsecureLoopback;
    }

    public void setAllowInsecureLoopback(boolean allowInsecureLoopback) {
        this.allowInsecureLoopback = allowInsecureLoopback;
    }

    public String getSystemPrompt() {
        return systemPrompt;
    }

    public void setSystemPrompt(String systemPrompt) {
        this.systemPrompt = nullSafe(systemPrompt);
    }

    public String getUpdateFeed() {
        return updateFeed;
    }

    public void setUpdateFeed(String updateFeed) {
        this.updateFeed = nullSafe(updateFeed).trim();
    }

    public int getChatMaxTurns() {
        return chatMaxTurns;
    }

    public void setChatMaxTurns(int chatMaxTurns) {
        this.chatMaxTurns = chatMaxTurns;
    }

    public String getSensitiveTerms() {
        return sensitiveTerms;
    }

    public void setSensitiveTerms(String value) {
        sensitiveTerms = nullSafe(value).strip();
    }

    public AgentCatalog getAgents() {
        return agents;
    }

    public void setAgents(AgentCatalog value) {
        agents = value;
    }
}
