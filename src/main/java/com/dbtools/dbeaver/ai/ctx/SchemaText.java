package com.dbtools.dbeaver.ai.ctx;

import java.util.List;

/** Формирует текст контекста схемы с жёстким бюджетом символов. */
public final class SchemaText {

    private SchemaText() {
    }

    public static String render(String header, List<TableInfo> tables, int maxChars) {
        StringBuilder sb = new StringBuilder();
        if (header != null && !header.isBlank()) {
            sb.append(header).append('\n');
        }
        int omitted = 0;
        for (TableInfo table : tables) {
            StringBuilder block = new StringBuilder();
            block.append("CREATE TABLE ").append(table.getName()).append(" (\n");
            List<TableInfo.ColumnInfo> columns = table.getColumns();
            for (int i = 0; i < columns.size(); i++) {
                TableInfo.ColumnInfo column = columns.get(i);
                block.append("  ").append(column.getName()).append(' ')
                     .append(column.getTypeName());
                block.append(i + 1 < columns.size() ? ",\n" : "\n");
            }
            block.append(");\n");
            if (sb.length() + block.length() > maxChars) {
                omitted++;
                continue;
            }
            sb.append(block);
        }
        if (omitted > 0) {
            sb.append("-- ещё ").append(omitted)
              .append(" таблиц(ы) не поместились в лимит контекста\n");
        }
        return sb.toString();
    }
}
