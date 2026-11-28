package com.dbtools.dbeaver.ai.net;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import com.dbtools.dbeaver.ai.json.MiniJson;
import com.dbtools.dbeaver.ai.prefs.AgentCatalog;

/** Локальная история диалогов. В неё попадают только подготовленные сообщения. */
public final class ChatHistory {
    private final Path directory;

    public ChatHistory(Path directory) {
        this.directory = directory;
    }

    public static final class Dialog {
        private final UUID id;
        private final String scope;
        private String agentId;
        private String agentName;
        private String modelProfileId = "";
        private final List<ChatMessage> messages;
        private Instant updated;
        private String metadata = "";
        private String summary = "";
        private int summarizedMessages;

        public Dialog(String scope) {
            this(scope, AgentCatalog.DEFAULT_ID, AgentCatalog.DEFAULT_AGENT.name());
        }

        public Dialog(String scope, String agentId, String agentName) {
            this(UUID.randomUUID(), scope, agentId, agentName, new ArrayList<>(), Instant.now());
        }

        private Dialog(UUID id, String scope, String agentId, String agentName,
                       List<ChatMessage> messages, Instant updated) {
            this.id = id;
            this.scope = scope;
            this.agentId = agentId;
            this.agentName = agentName;
            this.messages = messages;
            this.updated = updated;
        }

        public String scope() {
            return scope;
        }

        public String agentId() {
            return agentId;
        }

        public String agentName() {
            return agentName;
        }

        public void setAgent(String id, String name) {
            agentId = id;
            agentName = name;
        }

        public String modelProfileId() {
            return modelProfileId;
        }

        public void setModelProfileId(String id) {
            modelProfileId = id;
        }

        public Instant updated() {
            return updated;
        }

        public String metadata() {
            return metadata;
        }

        public void setMetadata(String value) {
            metadata = value;
        }

        public String title() {
            if (messages.isEmpty()) {
                return "Новый диалог";
            }
            String first = messages.get(0).getContent().replaceAll("\\s+", " ").strip();
            return first.length() > 62 ? first.substring(0, 61) + "…" : first;
        }

        public List<ChatMessage> messages() {
            return List.copyOf(messages);
        }

        public List<ChatMessage> recent(int count) {
            int start = Math.max(0, messages.size() - count);
            if (start < messages.size() && ChatMessage.ASSISTANT.equals(messages.get(start).getRole())) {
                start++;
            }
            return List.copyOf(messages.subList(start, messages.size()));
        }

        public List<ChatMessage> contextMessages(int count) {
            int start = Math.max(summarizedMessages, count > 0 ? messages.size() - count : 0);
            if (start > 0 && start < messages.size() && ChatMessage.ASSISTANT.equals(messages.get(start).getRole())) {
                start++;
            }
            return List.copyOf(messages.subList(start, messages.size()));
        }

        public int messageCount() {
            return messages.size();
        }

        public ChatMessage lastMessage() {
            return messages.isEmpty() ? null : messages.get(messages.size() - 1);
        }

        public List<ChatMessage> unsummarizedMessages() {
            return List.copyOf(messages.subList(summarizedMessages, messages.size()));
        }

        public boolean canCompact() {
            return summarizedMessages < messages.size();
        }

        public String summary() {
            return summary;
        }

        public int summarizedMessages() {
            return summarizedMessages;
        }

        public void setSummary(String value, int count) {
            summary = value.isBlank() || count <= 0 || count > messages.size() ? "" : value;
            summarizedMessages = summary.isBlank() ? 0 : count;
        }

        public void add(ChatMessage message) {
            messages.add(message);
            updated = Instant.now();
        }
    }

    public List<Dialog> load() throws IOException {
        if (!Files.exists(directory)) {
            return List.of();
        }
        List<Dialog> dialogs = new ArrayList<>();
        try (var files = Files.newDirectoryStream(directory, "*.json")) {
            for (Path file : files) {
                try {
                    Dialog dialog = decode(file);
                    if (dialog != null) {
                        dialogs.add(dialog);
                    }
                } catch (IOException | IllegalArgumentException | java.time.DateTimeException e) {
                    // Повреждённая запись не блокирует остальные диалоги.
                }
            }
        }
        dialogs.sort(Comparator.comparing(Dialog::updated).reversed());
        return dialogs;
    }

    private static Dialog decode(Path file) throws IOException {
        UUID id = UUID.fromString(file.getFileName().toString().replaceFirst("\\.json$", ""));
        if (!(MiniJson.parse(Files.readString(file, StandardCharsets.UTF_8)) instanceof Map<?, ?> json)
                || !(json.get("scope") instanceof String scope)
                || !(json.get("updated") instanceof String updated)
                || !(json.get("messages") instanceof List<?> messages)) {
            return null;
        }
        List<ChatMessage> result = new ArrayList<>();
        for (Object entry : messages) {
            if (entry instanceof Map<?, ?> message && message.get("role") instanceof String role
                    && (ChatMessage.USER.equals(role) || ChatMessage.ASSISTANT.equals(role))
                    && message.get("content") instanceof String content) {
                String name = message.get("agentName") instanceof String value ? value
                    : json.get("agentName") instanceof String legacy ? legacy : AgentCatalog.DEFAULT_AGENT.name();
                result.add(new ChatMessage(role, content, name));
            }
        }
        if (result.isEmpty()) {
            return null;
        }
        String agentId = json.get("agentId") instanceof String value ? value : AgentCatalog.DEFAULT_ID;
        String agentName = json.get("agentName") instanceof String value ? value : AgentCatalog.DEFAULT_AGENT.name();
        Dialog dialog = new Dialog(id, scope, agentId, agentName, result, Instant.parse(updated));
        if (json.get("metadata") instanceof String metadata) {
            dialog.setMetadata(metadata);
        }
        if (json.get("modelProfileId") instanceof String modelProfileId) {
            dialog.setModelProfileId(modelProfileId);
        }
        if (json.get("summary") instanceof String summary && json.get("summarizedMessages") instanceof Number count) {
            dialog.setSummary(summary, count.intValue());
        }
        return dialog;
    }

    public void save(Dialog dialog) throws IOException {
        Files.createDirectories(directory);
        StringBuilder json = new StringBuilder("{\"scope\":").append(MiniJson.quote(dialog.scope))
            .append(",\"agentId\":").append(MiniJson.quote(dialog.agentId))
            .append(",\"agentName\":").append(MiniJson.quote(dialog.agentName))
            .append(",\"modelProfileId\":").append(MiniJson.quote(dialog.modelProfileId))
            .append(",\"updated\":").append(MiniJson.quote(dialog.updated.toString()))
            .append(",\"metadata\":").append(MiniJson.quote(dialog.metadata))
            .append(",\"summary\":").append(MiniJson.quote(dialog.summary))
            .append(",\"summarizedMessages\":").append(dialog.summarizedMessages)
            .append(",\"messages\":[");
        String delimiter = "";
        for (ChatMessage message : dialog.messages) {
            json.append(delimiter).append("{\"role\":").append(MiniJson.quote(message.getRole()))
                .append(",\"content\":").append(MiniJson.quote(message.getContent()))
                .append(",\"agentName\":").append(MiniJson.quote(message.getAgentName())).append('}');
            delimiter = ",";
        }
        json.append("]}");
        Path temp = Files.createTempFile(directory, dialog.id.toString(), ".tmp");
        try {
            Files.writeString(temp, json, StandardCharsets.UTF_8);
            Path target = directory.resolve(dialog.id + ".json");
            try {
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
