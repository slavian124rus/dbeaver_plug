package com.dbtools.dbeaver.ai.audit;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;

/**
 * Append-only журнал: кто, когда, по какому соединению, сколько символов ушло, хеш payload.
 * Содержимое запроса и ответа в журнал НЕ пишется — только SHA-256, чтобы можно было
 * доказать, что именно отправлялось, не храня сами данные.
 */
public final class AuditLog {

    private final Path path;

    public AuditLog(String path) {
        this.path = (path == null || path.isBlank()) ? null : Path.of(path);
    }

    public boolean isEnabled() {
        return path != null;
    }

    public synchronized void record(String user, String connection, String action,
                                    int chars, String sha256, int status, long durationMs) {
        if (path == null) {
            return;
        }
        String hash = (sha256 == null || sha256.length() < 16) ? "-" : sha256.substring(0, 16);
        String line = String.join("\t",
            Instant.now().toString(),
            safe(user), safe(connection), safe(action),
            Integer.toString(chars), hash, Integer.toString(status), Long.toString(durationMs))
            + System.lineSeparator();
        try {
            Path parent = path.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(path, line, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            // аудит не должен ломать работу пользователя
            System.err.println("[ai-plugin] аудит не записан: " + e.getMessage());
        }
    }

    private static String safe(String value) {
        if (value == null) {
            return "-";
        }
        return value.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
    }

    public static String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            return null;
        }
    }
}
