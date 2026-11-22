package com.dbtools.dbeaver.ai;

import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.model.secret.DBSSecretController;

/**
 * Ключ LLM хранится только в защищённом хранилище ОС (через DBeaver).
 * В файлах настроек, логах и jar ключа нет и быть не может.
 */
public final class SecretStore {

    public static final String KEY = "com.dbtools.dbeaver.ai/api-key";

    private SecretStore() {
    }

    public static String getApiKey() {
        try {
            DBSSecretController controller = DBSSecretController.getGlobalSecretController();
            if (controller == null) {
                return null;
            }
            String value = controller.getPrivateSecretValue(KEY);
            return (value == null || value.isBlank()) ? null : value;
        } catch (DBException | RuntimeException e) {
            return null;
        }
    }

    public static void setApiKey(String value) throws DBException {
        DBSSecretController controller = DBSSecretController.getGlobalSecretController();
        if (controller == null) {
            throw new DBException("Хранилище секретов DBeaver недоступно");
        }
        controller.setPrivateSecretValue(KEY, value);
        controller.flushChanges();
    }

    /** Удаляет сохранённый ключ (значение заменяется пустым). */
    public static void clearApiKey() throws DBException {
        DBSSecretController controller = DBSSecretController.getGlobalSecretController();
        if (controller == null) {
            throw new DBException("Хранилище секретов DBeaver недоступно");
        }
        controller.setPrivateSecretValue(KEY, "");
        controller.flushChanges();
    }

    /** Короткое представление ключа для интерфейса: «…abcd». */
    public static String maskedTail(String key) {
        if (key == null || key.isBlank()) {
            return "не задан";
        }
        return key.length() <= 4 ? "****" : "…" + key.substring(key.length() - 4);
    }
}
