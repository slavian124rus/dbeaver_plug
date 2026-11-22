package com.dbtools.dbeaver.ai.sql;

/** Собирает текст запроса к модели. Отдельно от клиента — чтобы можно было тестировать. */
public final class PromptFactory {

    public enum Task { EXPLAIN, GENERATE, FIX, REWRITE }

    private PromptFactory() {
    }

    public static String build(Task task, String schemaText, String sql, String userText) {
        StringBuilder sb = new StringBuilder();
        switch (task) {
            case EXPLAIN:
                sb.append("Объясни, что делает SQL-запрос: назначение, какие таблицы читаются, ")
                  .append("условия отбора, риски по производительности. ")
                  .append("Отвечай по-русски, без вступлений.\n\n");
                break;
            case GENERATE:
                sb.append("Напиши SQL-запрос по описанию. Только SQL, без пояснений. ")
                  .append("Используй только таблицы и колонки из схемы ниже.\n\n");
                break;
            case FIX:
                sb.append("Найди причину ошибки SQL и предложи исправленный запрос. ")
                  .append("Сначала одна строка с причиной, затем исправленный SQL.\n\n");
                break;
            case REWRITE:
                sb.append("Перепиши SQL-фрагмент по заданию пользователя. ")
                  .append("Верни ТОЛЬКО новый текст фрагмента, без пояснений, ")
                  .append("без markdown-разметки и без обрамляющих ```.\n\n");
                break;
            default:
                break;
        }
        if (schemaText != null && !schemaText.isBlank()) {
            sb.append("### Схема базы\n").append(schemaText).append('\n');
        }
        if (sql != null && !sql.isBlank()) {
            sb.append("### SQL\n").append(sql).append('\n');
        }
        if (userText != null && !userText.isBlank()) {
            sb.append("### Задание\n").append(userText).append('\n');
        }
        return sb.toString();
    }

    /** Пользовательское сообщение чата: вопрос + необязательный код и схема. */
    public static String composeChat(String question, String code, String schema) {
        StringBuilder sb = new StringBuilder();
        sb.append(question == null ? "" : question).append('\n');
        if (code != null && !code.isBlank()) {
            sb.append("\n### Код\n").append(code).append('\n');
        }
        if (schema != null && !schema.isBlank()) {
            sb.append("\n### Схема базы (только имена и типы)\n").append(schema).append('\n');
        }
        return sb.toString();
    }

    /** Промпт для правки выделенного фрагмента: на выходе — только новый код. */
    public static String buildRewrite(String schemaText, String fragment, String instruction) {
        StringBuilder sb = new StringBuilder();
        sb.append("Ты редактируешь SQL-код. Верни только новый текст фрагмента, ")
          .append("без пояснений и без markdown.\n\n");
        if (schemaText != null && !schemaText.isBlank()) {
            sb.append("### Схема базы (только имена и типы)\n").append(schemaText).append('\n');
        }
        sb.append("### Текущий фрагмент\n").append(fragment == null ? "" : fragment).append('\n');
        sb.append("### Что изменить\n").append(instruction == null ? "" : instruction).append('\n');
        return sb.toString();
    }
}
