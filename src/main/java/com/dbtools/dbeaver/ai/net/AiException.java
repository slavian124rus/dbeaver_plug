package com.dbtools.dbeaver.ai.net;

/** Ошибка взаимодействия с LLM. Сообщение пригодно для показа пользователю. */
public class AiException extends Exception {

    private static final long serialVersionUID = 1L;

    public AiException(String message) {
        super(message);
    }

    public AiException(String message, Throwable cause) {
        super(message, cause);
    }
}
