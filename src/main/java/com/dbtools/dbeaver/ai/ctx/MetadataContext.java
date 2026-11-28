package com.dbtools.dbeaver.ai.ctx;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.model.DBPDataSource;
import org.jkiss.dbeaver.model.DBPDataSourceContainer;
import org.jkiss.dbeaver.model.DBPScriptObject;
import org.jkiss.dbeaver.model.DBUtils;
import org.jkiss.dbeaver.model.exec.DBCExecutionContext;
import org.jkiss.dbeaver.model.runtime.DBRProgressMonitor;
import org.jkiss.dbeaver.model.struct.DBSEntity;
import org.jkiss.dbeaver.model.struct.DBSEntityAssociation;
import org.jkiss.dbeaver.model.struct.DBSEntityConstraint;
import org.jkiss.dbeaver.model.struct.DBSEntityReferrer;
import org.jkiss.dbeaver.model.struct.DBSObject;
import org.jkiss.dbeaver.model.struct.DBSObjectContainer;
import org.jkiss.dbeaver.model.struct.DBSInstance;
import org.jkiss.dbeaver.model.struct.rdb.DBSProcedure;
import org.jkiss.dbeaver.model.struct.rdb.DBSProcedureContainer;
import org.jkiss.dbeaver.model.struct.rdb.DBSSchema;
import org.jkiss.dbeaver.model.struct.rdb.DBSTable;
import com.dbtools.dbeaver.ai.sql.SqlRedactor;

/** Контекст каталога для одного соединения. Плагин запрашивает только структуру. */
public record MetadataContext(DBCExecutionContext execution, DBSObject selected) {
    private static final int MAX_MEMBERS = 100;
    private static final int MAX_OVERLOADS = 8;
    private static final int MAX_CATALOG_CHARS = 4_000;

    public record Batch(String text, List<MetadataRequest> dependencies, int found, int missing) {}

    public static MetadataContext from(EditorContext editor) {
        return new MetadataContext(editor.getExecutionContext(), null);
    }

    public boolean canReadCatalog() {
        if (execution == null) {
            return false;
        }
        return isCatalogSource(execution.getDataSource());
    }

    public static boolean isCatalogSource(DBPDataSource source) {
        if (source == null || !source.getContainer().isConnected()) {
            return false;
        }
        var info = source.getInfo();
        return info != null && !info.isDynamicMetadata()
            && !Boolean.TRUE.equals(source.getDataSourceFeature(DBPDataSource.FEATURE_DOCUMENT_DATA_SOURCE));
    }

    static boolean isPostgres(DBCExecutionContext context) {
        return "PostgreSQL".equalsIgnoreCase(databaseProduct(context));
    }

    static boolean isMysql(DBCExecutionContext context) {
        String product = databaseProduct(context);
        return "MySQL".equalsIgnoreCase(product) || "MariaDB".equalsIgnoreCase(product);
    }

    private static String databaseProduct(DBCExecutionContext context) {
        var source = context == null ? null : context.getDataSource();
        if (source == null || source.getContainer() == null || !source.getContainer().isConnected()) {
            return "";
        }
        var info = source.getInfo();
        return info == null ? "" : info.getDatabaseProductName();
    }

    public boolean postgresSql() {
        return isPostgres(execution);
    }

    public boolean mysqlSql() {
        return isMysql(execution);
    }

    public String connectionId() {
        DBSInstance instance = execution == null ? null : execution.getOwnerInstance();
        return execution == null ? "" : container().getId() + (instance == null ? "" : "\n" + instance.getName());
    }

    public String connectionName() {
        if (execution == null) {
            return "Соединение не выбрано";
        }
        String name = container().getName();
        DBSInstance instance = execution.getOwnerInstance();
        return instance == null || name.equals(instance.getName()) ? name : name + " / " + instance.getName();
    }

    private DBPDataSourceContainer container() {
        return execution.getDataSource().getContainer();
    }

    public static MetadataRequest reference(DBSObject object) {
        MetadataRequest.Kind kind = object instanceof DBSProcedure ? MetadataRequest.Kind.ROUTINE
            : object instanceof DBSTable ? MetadataRequest.Kind.TABLE : null;
        if (kind == null) {
            return null;
        }
        DBSObject parent = object.getParentObject();
        String name = parent == null || parent == object.getDataSource()
            || parent instanceof DBPDataSourceContainer
            ? object.getName() : parent.getName() + "." + object.getName();
        try {
            return new MetadataRequest(kind, name);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    public Batch collect(List<MetadataRequest> requests, SqlRedactor redactor, int limit,
                         DBRProgressMonitor monitor) {
        StringBuilder result = new StringBuilder();
        Set<MetadataRequest> dependencies = new LinkedHashSet<>();
        int found = 0;
        int missing = 0;
        if (!canReadCatalog()) {
            return new Batch("", List.of(), 0, requests.size());
        }
        for (MetadataRequest request : requests) {
            if (monitor.isCanceled() || result.length() >= limit) {
                break;
            }
            try {
                if (request.kind() == MetadataRequest.Kind.CATALOG) {
                    appendCatalog(result, request.name(), redactor,
                        Math.min(limit, result.length() + MAX_CATALOG_CHARS), monitor);
                    found++;
                    continue;
                }
                List<? extends DBSObject> objects = resolve(request, monitor);
                if (objects.isEmpty()) {
                    missing++;
                    append(result, "Объект недоступен · " + redactor.name(request.name()) + "\n", limit);
                    continue;
                }
                for (DBSObject object : objects) {
                    if (monitor.isCanceled() || result.length() >= limit) {
                        break;
                    }
                    if (object instanceof DBSProcedure routine) {
                        append(result, routine(routine, request, redactor, dependencies,
                            postgresSql(), mysqlSql(), monitor), limit);
                    } else if (object instanceof DBSTable table) {
                        append(result, table(table, request, redactor, monitor), limit);
                    }
                }
                found++;
            } catch (DBException e) {
                missing++;
                append(result, "Метаданные недоступны · " + redactor.name(request.name()) + "\n", limit);
            }
        }
        return new Batch(result.toString(), List.copyOf(dependencies), found, missing);
    }

    private List<? extends DBSObject> resolve(MetadataRequest request, DBRProgressMonitor monitor)
            throws DBException {
        MetadataRequest direct = reference(selected);
        if (direct != null && selected.getDataSource() == execution.getDataSource()
                && request.equals(direct)) {
            return List.of(selected);
        }
        String[] path = request.name().split("\\.");
        String name = path[path.length - 1];
        DBSObject scope = activeScope();
        if (path.length > 1) {
            scope = resolveScope(scope, path, monitor);
        } else if (!(scope instanceof DBSSchema) && isPostgres(execution)) {
            scope = resolveScope(scope, new String[] {activeSchemaName(), name}, monitor);
        }
        if (scope == null || (scope != execution.getDataSource()
                && scope.getDataSource() != execution.getDataSource())) {
            return List.of();
        }
        if (request.kind() != MetadataRequest.Kind.TABLE && scope instanceof DBSProcedureContainer routines) {
            Collection<? extends DBSProcedure> procedures = routines.getProcedures(monitor);
            if (procedures != null) {
                List<? extends DBSProcedure> exact = procedures.stream()
                    .filter(item -> name.equals(item.getName())).limit(MAX_OVERLOADS).toList();
                if (!exact.isEmpty()) {
                    return exact;
                }
                List<? extends DBSProcedure> folded = procedures.stream()
                    .filter(item -> name.equalsIgnoreCase(item.getName())).limit(MAX_OVERLOADS + 1).toList();
                if (folded.stream().map(DBSProcedure::getName).distinct().count() == 1
                        && folded.size() <= MAX_OVERLOADS) {
                    return folded;
                }
            }
        }
        if (request.kind() != MetadataRequest.Kind.ROUTINE && scope instanceof DBSObjectContainer objects) {
            DBSObject child = objects.getChild(monitor, name);
            if (child == null) {
                Collection<? extends DBSObject> children = objects.getChildren(monitor);
                if (children != null) {
                    List<? extends DBSObject> folded = children.stream()
                        .filter(item -> item instanceof DBSTable && name.equalsIgnoreCase(item.getName()))
                        .limit(2).toList();
                    child = folded.size() == 1 ? folded.get(0) : null;
                }
            }
            if (child instanceof DBSTable) {
                return List.of(child);
            }
        }
        return List.of();
    }

    private DBSObject activeScope() {
        DBSObject scope = selected != null ? selected.getParentObject()
            : DBUtils.getActiveInstanceObject(execution);
        if (scope == null) {
            scope = execution.getOwnerInstance();
        }
        return scope == null ? execution.getDataSource() : scope;
    }

    public String activeSchemaName() {
        if (selected != null && selected.getParentObject() instanceof DBSSchema schema) {
            return schema.getName();
        }
        var defaults = execution == null ? null : execution.getContextDefaults();
        var schema = defaults == null ? null : defaults.getDefaultSchema();
        return schema == null ? (isPostgres(execution) ? "public" : "") : schema.getName();
    }

    /** Список имён для локального выбора. Определения и поля загружаются отдельно. */
    public List<MetadataRequest> browse(String schemaName, DBRProgressMonitor monitor) throws DBException {
        if (!canReadCatalog() || monitor.isCanceled()) {
            return List.of();
        }
        if (schemaName.isBlank()) {
            schemaName = activeSchemaName();
        }
        DBSObject scope = schemaName.isBlank() ? activeScope()
            : resolveScope(activeScope(), (schemaName + "._").split("\\."), monitor);
        if (scope == null) {
            throw new DBException("Схема не найдена в выбранной базе: " + schemaName);
        }
        Set<MetadataRequest> names = new LinkedHashSet<>();
        if (scope instanceof DBSProcedureContainer routines) {
            Collection<? extends DBSProcedure> procedures = routines.getProcedures(monitor);
            if (procedures != null) {
                procedures.stream().map(MetadataContext::reference).filter(java.util.Objects::nonNull)
                    .forEach(names::add);
            }
        }
        if (scope instanceof DBSObjectContainer objects && !monitor.isCanceled()) {
            Collection<? extends DBSObject> children = objects.getChildren(monitor);
            if (children != null) {
                children.stream().map(MetadataContext::reference).filter(java.util.Objects::nonNull)
                    .forEach(names::add);
            }
        }
        return names.stream().sorted(java.util.Comparator.comparing(MetadataRequest::name,
            String.CASE_INSENSITIVE_ORDER).thenComparing(MetadataRequest::kind)).toList();
    }

    private void appendCatalog(StringBuilder result, String schema, SqlRedactor redactor,
                               int limit, DBRProgressMonitor monitor) throws DBException {
        List<MetadataRequest> names = browse(schema, monitor);
        append(result, "\nСписок объектов схемы · " + redactor.name(schema) + "\n", limit);
        if (names.isEmpty()) {
            append(result, "  Нет доступных объектов\n", limit);
        }
        for (MetadataRequest name : names) {
            if (monitor.isCanceled()) {
                return;
            }
            String line = "  " + redactor.name(name.label()) + "\n";
            if (result.length() + line.length() + 25 > limit) {
                append(result, "  [Список сокращён]\n", limit);
                break;
            }
            result.append(line);
        }
    }

    private DBSObject resolveScope(DBSObject active, String[] path, DBRProgressMonitor monitor)
            throws DBException {
        Set<DBSObject> visited = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        for (DBSObject ancestor = active; ancestor != null && visited.add(ancestor);
                ancestor = ancestor.getParentObject()) {
            if (ancestor instanceof DBPDataSourceContainer) {
                break;
            }
            DBSObject current = ancestor;
            int i = path[0].equals(ancestor.getName()) ? 1 : 0;
            for (; i < path.length - 1 && current instanceof DBSObjectContainer container; i++) {
                current = container.getChild(monitor, path[i]);
            }
            if (i == path.length - 1 && current != null) {
                return current;
            }
        }
        DBSInstance instance = execution.getOwnerInstance();
        if (instance instanceof DBSObjectContainer container && !visited.contains(instance)
                && path.length == 2 && !monitor.isCanceled()) {
            return container.getChild(monitor, path[0]);
        }
        return null;
    }

    private static String routine(DBSProcedure routine, MetadataRequest request, SqlRedactor redactor,
                                  Set<MetadataRequest> dependencies, boolean postgres, boolean mysql,
                                  DBRProgressMonitor monitor) {
        StringBuilder result = new StringBuilder("\n").append(routine.getProcedureType()).append(' ')
            .append(redactor.name(request.name())).append('\n');
        try {
            var parameters = routine.getParameters(monitor);
            if (parameters != null) {
                for (var parameter : parameters.stream().limit(MAX_MEMBERS).toList()) {
                    var type = parameter.getParameterType();
                    result.append("  ").append(parameter.getParameterKind()).append(' ')
                        .append(redactor.name(parameter.getName())).append(' ')
                        .append(type == null ? "" : redactor.name(type.getTypeName())).append('\n');
                }
            }
        } catch (DBException e) {
            result.append("  Параметры недоступны\n");
        }
        if (routine instanceof DBPScriptObject source && !monitor.isCanceled()) {
            try {
                String definition = redactor.sql(source.getObjectDefinitionText(monitor, Map.of()), postgres, mysql);
                if (definition != null && !definition.isBlank()) {
                    for (MetadataRequest dependency : MetadataRequest.dependencies(definition)) {
                        if (dependency.kind() == MetadataRequest.Kind.TABLE && !dependency.name().contains(".")
                                && request.name().contains(".")) {
                            String schema = request.name().substring(0, request.name().lastIndexOf('.'));
                            if (schema.length() + dependency.name().length() < 256) {
                                dependencies.add(new MetadataRequest(dependency.kind(),
                                    schema + "." + dependency.name()));
                            }
                        } else {
                            dependencies.add(dependency);
                        }
                    }
                    return result.append('\n').append(definition).append('\n').toString();
                }
            } catch (DBException e) {
                // Некоторые драйверы не предоставляют текст определения.
            }
        }
        return result.append("  Определение недоступно\n").toString();
    }

    private static String table(DBSEntity table, MetadataRequest request, SqlRedactor redactor,
                                DBRProgressMonitor monitor) {
        StringBuilder result = new StringBuilder("\nТаблица · ").append(redactor.name(request.name()))
            .append('\n');
        try {
            var columns = table.getAttributes(monitor);
            if (columns != null) {
                columns.stream().limit(MAX_MEMBERS).forEach(column -> result.append("  ")
                    .append(redactor.name(column.getName())).append(' ')
                    .append(redactor.name(column.getTypeName())).append('\n'));
                if (columns.size() > MAX_MEMBERS) {
                    result.append("  Остальные колонки опущены\n");
                }
            }
        } catch (DBException e) {
            result.append("  Колонки недоступны\n");
        }
        try {
            appendKeys(result, table.getConstraints(monitor), redactor, monitor);
        } catch (DBException e) {
            result.append("  Ограничения недоступны\n");
        }
        try {
            appendKeys(result, table.getAssociations(monitor), redactor, monitor);
        } catch (DBException e) {
            result.append("  Внешние ключи недоступны\n");
        }
        return result.toString();
    }

    private static void appendKeys(StringBuilder result, Collection<? extends DBSEntityConstraint> keys,
                                   SqlRedactor redactor, DBRProgressMonitor monitor) throws DBException {
        if (keys == null) {
            return;
        }
        for (DBSEntityConstraint key : keys.stream().limit(MAX_MEMBERS).toList()) {
            if (monitor.isCanceled()) {
                return;
            }
            result.append("  ").append(redactor.name(key.getConstraintType().getName()))
                .append(' ').append(redactor.name(key.getName()));
            if (key instanceof DBSEntityReferrer referrer) {
                var references = referrer.getAttributeReferences(monitor);
                if (references != null) {
                    List<String> columns = new ArrayList<>();
                    references.stream().limit(MAX_MEMBERS).forEach(ref -> {
                        if (ref.getAttribute() != null) {
                            columns.add(redactor.name(ref.getAttribute().getName()));
                        }
                    });
                    result.append(" (").append(String.join(", ", columns)).append(')');
                }
            }
            if (key instanceof DBSEntityAssociation association && association.getAssociatedEntity() != null) {
                result.append(" → ").append(redactor.name(association.getAssociatedEntity().getName()));
            }
            result.append('\n');
        }
    }

    private static void append(StringBuilder result, String text, int limit) {
        int remaining = limit - result.length();
        String notice = "\n[Контекст сокращён]\n";
        if (text.length() <= remaining) {
            result.append(text);
        } else if (remaining > notice.length()) {
            result.append(text, 0, remaining - notice.length()).append(notice);
        }
    }
}
