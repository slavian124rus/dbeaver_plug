package com.dbtools.dbeaver.ai.ui;

import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import org.eclipse.jface.dialogs.InputDialog;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.jface.dialogs.ProgressMonitorDialog;
import org.eclipse.jface.viewers.LabelProvider;
import org.eclipse.jface.window.Window;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.ui.dialogs.ElementListSelectionDialog;
import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.model.runtime.DBRProgressMonitor;
import org.jkiss.dbeaver.model.runtime.DefaultProgressMonitor;
import org.jkiss.dbeaver.model.runtime.VoidProgressMonitor;
import org.jkiss.dbeaver.model.struct.DBSInstance;
import org.jkiss.dbeaver.runtime.DBWorkbench;
import com.dbtools.dbeaver.ai.ctx.MetadataContext;
import com.dbtools.dbeaver.ai.ctx.MetadataRequest;
import com.dbtools.dbeaver.ai.sql.SqlRedactor;

final class CatalogPicker {
    private CatalogPicker() {}

    /** Только соединения и экземпляры, уже открытые в DBeaver. */
    static List<MetadataContext> connectedSources() {
        var results = new LinkedHashMap<String, MetadataContext>();
        var workspace = DBWorkbench.getPlatform().getWorkspace();
        for (var project : workspace.getProjects()) {
            if (!project.isOpen() || !project.isRegistryLoaded()) {
                continue;
            }
            for (var container : project.getDataSourceRegistry().getDataSources()) {
                if (!container.isConnected()) {
                    continue;
                }
                var source = container.getDataSource();
                if (!MetadataContext.isCatalogSource(source)) {
                    continue;
                }
                var instances = new java.util.LinkedHashSet<DBSInstance>();
                var available = source.getAvailableInstances();
                if (available != null) {
                    instances.addAll(available);
                }
                var defaultInstance = source.getDefaultInstance();
                if (defaultInstance != null) {
                    instances.add(defaultInstance);
                }
                for (var instance : instances) {
                    var execution = instance.getDefaultContext(new VoidProgressMonitor(), false);
                    if (execution == null || !execution.isConnected()) {
                        execution = java.util.Arrays.stream(instance.getAllContexts())
                            .filter(org.jkiss.dbeaver.model.exec.DBCExecutionContext::isConnected)
                            .findFirst().orElse(null);
                    }
                    if (execution != null) {
                        MetadataContext context = new MetadataContext(execution, null);
                        results.putIfAbsent(context.connectionId(), context);
                    }
                }
            }
        }
        return new ArrayList<>(results.values());
    }

    static MetadataContext chooseSource(Shell shell, List<MetadataContext> candidates) {
        return choose(shell, "Подключение для метаданных",
            "Выберите открытую базу DBeaver.", candidates, MetadataContext::connectionName);
    }

    static void browse(Shell shell, MetadataContext context, SqlRedactor redactor,
                       int maxChars, Consumer<MetadataRequest> addToChat) {
        InputDialog schema = new InputDialog(shell, "Каталог · " + context.connectionName(),
            "Укажите схему и подтвердите загрузку списка функций, процедур и таблиц.",
            context.activeSchemaName(), CatalogPicker::checkSchema);
        if (schema.open() != Window.OK) {
            return;
        }
        String schemaName = schema.getValue().strip();
        List<MetadataRequest> entries = load(shell, redactor, "Загрузка имён объектов…",
            monitor -> context.browse(schemaName, monitor));
        if (entries == null) {
            return;
        }
        if (entries.isEmpty()) {
            MessageDialog.openInformation(shell, "Каталог", "В этой схеме нет доступных объектов.");
            return;
        }
        MetadataRequest request = choose(shell, "Процедуры, функции и таблицы",
            "Найдите объект по имени.", entries, MetadataRequest::label);
        if (request == null) {
            return;
        }
        int action = new MessageDialog(shell, request.label(), null,
            "Добавьте объект в запрос или откройте его определение и структуру локально.",
            MessageDialog.QUESTION, new String[] {"В чат", "Открыть локально", "Отмена"}, 0).open();
        if (action == 0) {
            addToChat.accept(request);
        } else if (action == 1) {
            MetadataContext.Batch batch = load(shell, redactor, "Загрузка структуры…",
                monitor -> context.collect(List.of(request), redactor, maxChars, monitor));
            if (batch != null && !batch.text().isBlank()) {
                ContextPreviewDialog.inspect(shell, "Структура объекта", batch.text()).open();
            }
        }
    }

    private static String checkSchema(String value) {
        if (!value.isBlank()) {
            try {
                new MetadataRequest(MetadataRequest.Kind.ANY, value.strip() + "._");
            } catch (IllegalArgumentException e) {
                return "Укажите имя схемы или оставьте поле пустым для текущей схемы.";
            }
        }
        return null;
    }

    private static <T> T choose(Shell shell, String title, String message,
                                List<T> entries, Function<T, String> label) {
        LabelProvider provider = new LabelProvider() {
            @Override
            @SuppressWarnings("unchecked")
            public String getText(Object item) {
                return label.apply((T) item);
            }
        };
        ElementListSelectionDialog dialog = new ElementListSelectionDialog(shell, provider);
        dialog.setTitle(title);
        dialog.setMessage(message);
        dialog.setElements(entries.toArray());
        if (dialog.open() != Window.OK) {
            return null;
        }
        int index = entries.indexOf(dialog.getFirstResult());
        return index < 0 ? null : entries.get(index);
    }

    @FunctionalInterface
    private interface CatalogRead<T> {
        T load(DBRProgressMonitor monitor) throws DBException;
    }

    private static <T> T load(Shell shell, SqlRedactor redactor, String task, CatalogRead<T> catalogRead) {
        var result = new java.util.concurrent.atomic.AtomicReference<T>();
        try {
            new ProgressMonitorDialog(shell).run(true, true, monitor -> {
                monitor.beginTask(task, org.eclipse.core.runtime.IProgressMonitor.UNKNOWN);
                try {
                    T value = catalogRead.load(new DefaultProgressMonitor(monitor));
                    if (!monitor.isCanceled()) {
                        result.set(value);
                    }
                } catch (DBException e) {
                    throw new InvocationTargetException(e);
                } finally {
                    monitor.done();
                }
            });
        } catch (InvocationTargetException e) {
            MessageDialog.openError(shell, "Каталог", redactor.text(e.getCause().getMessage()));
        } catch (InterruptedException e) {
            return null;
        }
        return result.get();
    }
}
