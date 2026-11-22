package com.dbtools.dbeaver.ai.ctx;

import java.util.ArrayList;
import java.util.List;

/** Плоское представление таблицы: только имена и типы. Данные строк сюда не попадают. */
public final class TableInfo {

    private final String name;
    private final List<ColumnInfo> columns = new ArrayList<>();

    public TableInfo(String name) {
        this.name = name;
    }

    public void addColumn(String columnName, String typeName) {
        columns.add(new ColumnInfo(columnName, typeName));
    }

    public String getName() {
        return name;
    }

    public List<ColumnInfo> getColumns() {
        return columns;
    }

    /** Колонка: имя + тип. */
    public static final class ColumnInfo {

        private final String name;
        private final String typeName;

        public ColumnInfo(String name, String typeName) {
            this.name = name;
            this.typeName = typeName;
        }

        public String getName() {
            return name;
        }

        public String getTypeName() {
            return typeName;
        }
    }
}
