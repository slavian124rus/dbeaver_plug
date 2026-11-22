package com.dbtools.dbeaver.ai.ctx;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.model.DBUtils;
import org.jkiss.dbeaver.model.exec.DBCExecutionContext;
import org.jkiss.dbeaver.model.runtime.DBRProgressMonitor;
import org.jkiss.dbeaver.model.runtime.VoidProgressMonitor;
import org.jkiss.dbeaver.model.struct.DBSEntity;
import org.jkiss.dbeaver.model.struct.DBSEntityAttribute;
import org.jkiss.dbeaver.model.struct.DBSObject;
import org.jkiss.dbeaver.model.struct.DBSObjectContainer;

/** Собирает схему текущего соединения в плоскую модель. Только метаданные, без данных строк. */
public final class SchemaContextBuilder {

    private static final int MAX_TABLES = 200;
    private static final int MAX_COLUMNS = 100;

    private SchemaContextBuilder() {
    }

    public static List<TableInfo> collect(DBCExecutionContext context, DBRProgressMonitor monitor) {
        List<TableInfo> result = new ArrayList<>();
        if (context == null) {
            return result;
        }
        try {
            DBSObject active = DBUtils.getActiveInstanceObject(context);
            if (!(active instanceof DBSObjectContainer)) {
                return result;
            }
            Collection<? extends DBSObject> children =
                ((DBSObjectContainer) active).getChildren(monitor);
            if (children == null) {
                return result;
            }
            List<DBSObject> sorted = new ArrayList<>(children);
            sorted.sort(Comparator.comparing(DBSObject::getName,
                Comparator.nullsLast(String::compareTo)));
            for (DBSObject child : sorted) {
                if (result.size() >= MAX_TABLES) {
                    break;
                }
                if (child instanceof DBSEntity) {
                    result.add(toTable((DBSEntity) child, monitor));
                }
            }
        } catch (DBException e) {
            // недоступные метаданные не должны ломать работу пользователя
        }
        return result;
    }

    private static TableInfo toTable(DBSEntity entity, DBRProgressMonitor monitor) {
        TableInfo table = new TableInfo(entity.getName());
        try {
            List<? extends DBSEntityAttribute> attributes = entity.getAttributes(monitor);
            if (attributes != null) {
                for (DBSEntityAttribute attribute : attributes) {
                    if (table.getColumns().size() >= MAX_COLUMNS) {
                        break;
                    }
                    table.addColumn(attribute.getName(), attribute.getTypeName());
                }
            }
        } catch (DBException e) {
            // таблица без колонок лучше, чем отсутствие таблицы
        }
        return table;
    }

    /** Готовый текст контекста схемы для промпта. */
    public static String buildSchemaText(EditorContext editor, int maxChars) {
        if (editor == null || !editor.isConnected()) {
            return "";
        }
        String driver = editor.getContainer().getDriver() == null
            ? "unknown" : editor.getContainer().getDriver().getName();
        List<TableInfo> tables = collect(editor.getExecutionContext(), new VoidProgressMonitor());
        return SchemaText.render("-- СУБД: " + driver + ", соединение: "
            + editor.getConnectionName(), tables, maxChars);
    }
}
