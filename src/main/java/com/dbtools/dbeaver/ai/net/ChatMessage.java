package com.dbtools.dbeaver.ai.net;

/** Одно сообщение диалога в формате OpenAI chat completions. */
public final class ChatMessage {

    public static final String SYSTEM = "system";
    public static final String USER = "user";
    public static final String ASSISTANT = "assistant";

    private final String role;
    private final String content;
    private final String agentName;
    private final long estimatedTokens;

    public ChatMessage(String role, String content) {
        this(role, content, "");
    }

    public ChatMessage(String role, String content, String agentName) {
        this.role = role;
        this.content = content == null ? "" : content;
        this.agentName = agentName;
        this.estimatedTokens = ChatContext.estimate(this.content) + 6;
    }

    public static ChatMessage system(String content) {
        return new ChatMessage(SYSTEM, content);
    }

    public static ChatMessage user(String content) {
        return new ChatMessage(USER, content);
    }

    public static ChatMessage assistant(String content) {
        return new ChatMessage(ASSISTANT, content);
    }

    public String getRole() {
        return role;
    }

    public String getContent() {
        return content;
    }

    public String getAgentName() {
        return agentName;
    }

    long estimatedTokens() {
        return estimatedTokens;
    }
}
