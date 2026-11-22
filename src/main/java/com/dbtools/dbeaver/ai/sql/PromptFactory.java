package com.dbtools.dbeaver.ai.sql;

/** Собирает текст запроса к модели. Отдельно от клиента — чтобы можно было тестировать. */
public final class PromptFactory {

    public enum Task { EXPLAIN, GENERATE, FIX }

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
}
