package com.dbtools.dbeaver.ai;

import static com.dbtools.dbeaver.ai.TestRunner.check;
import static com.dbtools.dbeaver.ai.TestRunner.checkTrue;
import static com.dbtools.dbeaver.ai.TestRunner.run;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicInteger;
import org.jkiss.dbeaver.model.DBPDataSource;
import org.jkiss.dbeaver.model.DBPDataSourceContainer;
import org.jkiss.dbeaver.model.DBPDataSourceInfo;
import org.jkiss.dbeaver.model.DBPScriptObject;
import org.jkiss.dbeaver.model.exec.DBCExecutionContext;
import org.jkiss.dbeaver.model.runtime.DBRProgressMonitor;
import org.jkiss.dbeaver.model.struct.DBSEntity;
import org.jkiss.dbeaver.model.struct.DBSEntityAttribute;
import org.jkiss.dbeaver.model.struct.DBSEntityAttributeRef;
import org.jkiss.dbeaver.model.struct.DBSEntityConstraintType;
import org.jkiss.dbeaver.model.struct.DBSInstance;
import org.jkiss.dbeaver.model.struct.DBSObjectContainer;
import org.jkiss.dbeaver.model.struct.rdb.DBSProcedure;
import org.jkiss.dbeaver.model.struct.rdb.DBSProcedureContainer;
import org.jkiss.dbeaver.model.struct.rdb.DBSProcedureType;
import org.jkiss.dbeaver.model.struct.rdb.DBSSchema;
import org.jkiss.dbeaver.model.struct.rdb.DBSTable;
import org.jkiss.dbeaver.model.struct.rdb.DBSTableConstraint;
import com.dbtools.dbeaver.ai.audit.AuditLog;
import com.dbtools.dbeaver.ai.ctx.MetadataContext;
import com.dbtools.dbeaver.ai.ctx.MetadataRequest;
import com.dbtools.dbeaver.ai.json.MiniJson;
import com.dbtools.dbeaver.ai.net.AiClient;
import com.dbtools.dbeaver.ai.net.ChatContext;
import com.dbtools.dbeaver.ai.net.ChatMessage;
import com.dbtools.dbeaver.ai.sql.SqlRedactor;
import com.dbtools.dbeaver.ai.net.ChatWorkflow;
import com.dbtools.dbeaver.ai.prefs.AiSettings;
import com.dbtools.dbeaver.ai.prefs.PolicyResolver;

final class ChatWorkflowTest {
    private ChatWorkflowTest() {}

    private static final List<MetadataRequest> ROUTINE = MetadataRequest.mentions("@routine:sales.calculate");

    static void register() {
        run("workflow/automatic", () -> {
            Fixture db = new Fixture();
            Interaction ui = new Interaction(false, false);
            FakeTransport model = new FakeTransport(200, response("""
                {"metadata":[{"kind":"table","name":"sales.labels"}]}
                """), 200, response("Структура получена"));
            check("многошаговый ответ", "Структура получена",
                workflow(db, model, ui, true, true).run("Проверь функцию", null, ROUTINE, List.of(), ""));
            check("без диалогов подтверждения", 0, ui.requests.size());
            check("автоматическая загрузка определения", 1, db.sources.get());
            check("автоматическая загрузка зависимости и запроса модели", 2, db.tables.get());
            String payload = model.lastBody();
            checkTrue("структура и ключи отправлены", payload.contains("sales.orders")
                && payload.contains("sales.labels") && payload.contains("orders_pk") && payload.contains("int4"));
            checkTrue("чувствительные литералы и комментарии в определении скрыты",
                payload.contains("*****") && !payload.contains("knfmp_value") && !payload.contains("hidden-host"));
            checkTrue("маркеры комментариев из каталога не отправлены",
                !payload.contains("-- *****") && !payload.contains("/* ***** */"));
            checkTrue("контекст доступен для просмотра", ui.context.contains("CREATE FUNCTION sales.calculate"));
        });

        run("workflow/manual-decline", () -> {
            Fixture db = new Fixture();
            Interaction ui = new Interaction(false, true);
            FakeTransport model = new FakeTransport(200, response("""
                {"metadata":[{"kind":"table","name":"sales.labels"}]}
                """), 200, response("Ответ без контекста"));
            check("ответ после отказа", "Ответ без контекста",
                workflow(db, model, ui, true, false).run("Объясни", null, ROUTINE, List.of(), ""));
            check("два независимых запроса одобрения", 2, ui.requests.size());
            check("отказ предотвращает загрузку", 0, db.sources.get() + db.tables.get());
            check("отказ предотвращает передачу контекста", "", ui.context);
        });

        run("workflow/manual-preview-cancel", () -> {
            Fixture db = new Fixture();
            Interaction ui = new Interaction(true, false);
            FakeTransport model = new FakeTransport(200, response("Ответ"));
            check("отмена предпросмотра", null,
                workflow(db, model, ui, true, false).run("Объясни", null, ROUTINE, List.of(), ""));
            check("отмена блокирует отправку", 0, model.calls());
            check("ручное подтверждение функции и зависимости", 2, ui.requests.size());
            checkTrue("предпросмотр только после маскирования", ui.preview.contains("*****")
                && !ui.preview.contains("knfmp_value"));
        });

        run("workflow/no-metadata", () -> {
            Fixture db = new Fixture();
            Interaction ui = new Interaction(true, true);
            FakeTransport model = new FakeTransport(200, response("Ответ"));
            workflow(db, model, ui, false, true).run("Объясни", null, List.of(), List.of(), "saved_context");
            check("метаданные отключены", 0, db.sources.get() + db.tables.get());
            checkTrue("старый контекст не передаётся", !model.lastBody().contains("saved_context"));
        });

        run("workflow/strip-comments-from-cached-context", () -> {
            Fixture db = new Fixture();
            Interaction ui = new Interaction(true, true);
            FakeTransport model = new FakeTransport(200, response("Ответ"));
            workflow(db, model, ui, true, false).run("SELECT 1 -- QUESTION_PRIVATE", null, List.of(),
                List.of(ChatMessage.user("Вот запрос\n```sql\nSELECT 2 /* HISTORY_PRIVATE */\n```"),
                    ChatMessage.assistant("Проверил")), "SELECT 3 -- METADATA_PRIVATE", "",
                "Сводка\n-- SUMMARY_PRIVATE");
            String payload = model.lastBody();
            checkTrue("запрос, история, метаданные и сводка отфильтрованы",
                !payload.contains("_PRIVATE") && payload.contains("SELECT 1") && payload.contains("SELECT 2")
                    && payload.contains("SELECT 3") && payload.contains("Сводка"));
            checkTrue("предпросмотр использует очищенный контекст", !ui.preview.contains("_PRIVATE"));
        });

        run("workflow/no-connection", () -> {
            Interaction ui = new Interaction(true, true);
            FakeTransport model = new FakeTransport(200, response("Ответ"));
            String result = workflow(new MetadataContext(null, null), model, ui, true, false)
                .run("Что делает функция", null, ROUTINE, List.of(), "");
            checkTrue("причину отсутствия каталога сообщает плагин", result.contains("Подключение"));
            check("модель не получает запрос без явно указанного объекта", 0, model.calls());
        });

        run("workflow/typed-function-without-editor", () -> {
            Fixture db = new Fixture();
            Interaction ui = new Interaction(true, true);
            FakeTransport model = new FakeTransport(200, response("Сводка"));
            String question = "Что делает FUNCTION public.tax_form_details_report";
            List<MetadataRequest> mentions = MetadataRequest.mentions(question);
            check("ответ по каталогу без SQL-редактора", "Сводка",
                workflow(db.databaseContext(), model, ui, true, false).run(
                    question, null, mentions, List.of(), ""));
            check("реальный объект запрошен после согласия", mentions, ui.requests.get(0));
            checkTrue("DDL включён в запрос модели",
                model.lastBody().contains("CREATE FUNCTION public.tax_form_details_report"));
        });

        run("metadata/catalog-browser", () -> {
            Fixture db = new Fixture();
            List<MetadataRequest> items = db.databaseContext().browse("public", monitor());
            check("каталог показывает функцию и таблицу", List.of(
                new MetadataRequest(MetadataRequest.Kind.TABLE, "public.orders"),
                new MetadataRequest(MetadataRequest.Kind.ROUTINE, "public.tax_form_details_report")), items);
            check("листинг не загружает определения и колонки", 0, db.sources.get() + db.tables.get());
        });

        run("workflow/model-can-request-catalog", () -> {
            Fixture db = new Fixture();
            Interaction ui = new Interaction(true, true);
            FakeTransport model = new FakeTransport(200, response("""
                {"metadata":[{"kind":"catalog","name":"public"}]}
                """), 200, response("Список объектов"));
            check("модель получает список схемы", "Список объектов",
                workflow(db.databaseContext(), model, ui, true, false).run(
                    "Какие таблицы и функции есть в public?", null, List.of(), List.of(), ""));
            check("листинг требует согласия", List.of(new MetadataRequest(
                MetadataRequest.Kind.CATALOG, "public")), ui.requests.get(0));
            checkTrue("отправлены только имена из списка",
                model.lastBody().contains("public.orders")
                    && model.lastBody().contains("public.tax_form_details_report")
                    && !model.lastBody().contains("CREATE FUNCTION"));
        });

        run("workflow/agent-instructions-are-masked", () -> {
            Fixture db = new Fixture();
            Interaction ui = new Interaction(true, true);
            FakeTransport model = new FakeTransport(200, response("Готово"));
            workflow(db.databaseContext(), model, ui, false, false).run("Проверь", null,
                List.of(), List.of(), "", "Проверь индексы. Тестовый префикс: knfmp_hidden");
            checkTrue("роль агента добавлена в системное сообщение",
                model.lastBody().contains("Проверь индексы."));
            checkTrue("инструкции прошли маскирование", model.lastBody().contains("*****")
                && !model.lastBody().contains("knfmp_hidden"));
        });

        run("workflow/context-window-and-selected-model", () -> {
            AiSettings settings = new AiSettings();
            settings.setEndpoint("https://model.example.com/v1");
            settings.setModel("primary");
            var resolution = PolicyResolver.resolve(settings, new Properties(), null);
            FakeTransport model = new FakeTransport(200, response("Ответ"), 200, response("Ответ"));
            var client = new AiClient(resolution.policy(), model, new AuditLog(null), () -> null)
                .withModel("second");
            var context = new MetadataContext(null, null);
            List<ChatMessage> history = List.of(ChatMessage.user("OLD_MARKER " + "abcd ".repeat(180_000)),
                ChatMessage.assistant("OLD_ANSWER"), ChatMessage.user("NEW_MARKER"));
            new ChatWorkflow(client, resolution, context, false, false, new Interaction(true, true),
                monitor(), 256_000).run("Вопрос", null, List.of(), history, "", "", "Готовая сводка");
            checkTrue("большое окно сохраняет историю больше 256 КиБ",
                model.lastBody().contains("OLD_MARKER") && model.lastBody().contains("NEW_MARKER"));
            checkTrue("в JSON идентификатор выбранной модели и резерв ответа",
                model.lastBody().contains("\"model\":\"second\"") && model.lastBody().contains("\"max_tokens\":4096"));
            new ChatWorkflow(client, resolution, context, false, false, new Interaction(true, true),
                monitor(), 2_048).run("Вопрос", null, List.of(), history, "", "", "Готовая сводка");
            checkTrue("малое окно отбрасывает старый ход целиком",
                !model.lastBody().contains("OLD_MARKER") && !model.lastBody().contains("OLD_ANSWER")
                    && model.lastBody().contains("NEW_MARKER") && model.lastBody().contains("Готовая сводка"));
        });

        run("workflow/compaction-merges-chunks-and-masks-summary", () -> {
            AiSettings settings = new AiSettings();
            settings.setEndpoint("https://model.example.com/v1");
            settings.setModel("fixture");
            var resolution = PolicyResolver.resolve(settings, new Properties(), null);
            FakeTransport model = new FakeTransport(200, response("Первая часть knfmp_hidden"),
                200, response("Объединённая сводка"));
            var client = new AiClient(resolution.policy(), model, new AuditLog(null), () -> null);
            String summary = ChatContext.compact(client, 2_048, "test", "Начальная сводка",
                List.of(ChatMessage.user("abcd ".repeat(1_600) + "END_MARKER")),
                new SqlRedactor(""), () -> false);
            check("сводка второго запроса", "Объединённая сводка", summary);
            check("длинное сообщение разбито", 2, model.calls());
            checkTrue("в следующий запрос попали сводка и остаток сообщения",
                model.lastBody().contains("Первая часть *****") && model.lastBody().contains("END_MARKER")
                    && !model.lastBody().contains("knfmp_hidden"));
        });
    }

    private static ChatWorkflow workflow(Fixture db, FakeTransport transport, Interaction ui,
                                         boolean metadata, boolean auto) {
        return workflow(db.context(), transport, ui, metadata, auto);
    }

    private static ChatWorkflow workflow(MetadataContext context, FakeTransport transport, Interaction ui,
                                         boolean metadata, boolean auto) {
        AiSettings settings = new AiSettings();
        settings.setEndpoint("https://model.example.com/v1");
        settings.setModel("fixture");
        var resolution = PolicyResolver.resolve(settings, new Properties(), null);
        AiClient client = new AiClient(resolution.policy(), transport, new AuditLog(null), () -> null);
        return new ChatWorkflow(client, resolution, context, metadata, auto, ui, monitor());
    }

    private static DBRProgressMonitor monitor() {
        return simple(DBRProgressMonitor.class, Map.of("isCanceled", false));
    }

    private static String response(String content) {
        return "{\"choices\":[{\"message\":{\"content\":" + MiniJson.quote(content) + "}}]}";
    }

    private static final class Interaction implements ChatWorkflow.Interaction {
        final List<List<MetadataRequest>> requests = new ArrayList<>();
        final boolean approved;
        final boolean sent;
        String context = "";
        String preview = "";

        Interaction(boolean approved, boolean sent) {
            this.approved = approved;
            this.sent = sent;
        }

        @Override
        public boolean approve(List<MetadataRequest> batch) {
            requests.add(batch);
            return approved;
        }

        @Override
        public boolean preview(String text) {
            preview = text;
            return sent;
        }

        @Override
        public void started() {}

        @Override
        public void status(String message) {}

        @Override
        public void context(String text) {
            context = text;
        }
    }

    private static final class Fixture {
        final AtomicInteger tables = new AtomicInteger();
        final AtomicInteger sources = new AtomicInteger();
        final DBPDataSourceContainer container = simple(DBPDataSourceContainer.class,
            Map.of("getName", "Test", "getId", "test", "isConnected", true));
        final DBPDataSource source = simple(DBPDataSource.class, Map.of(
            "getContainer", container, "getDataSourceFeature", false,
            "getInfo", simple(DBPDataSourceInfo.class, Map.of("isDynamicMetadata", false,
                "getDatabaseProductName", "PostgreSQL"))));
        final DBSEntity orders = table("orders");
        final DBSEntity labels = table("labels");
        final DBSSchema schema = proxy(DBSSchema.class, (proxy, method, args) -> switch (method.getName()) {
            case "getName" -> "sales";
            case "getDataSource", "getParentObject" -> source;
            case "getChild" -> Map.of("orders", orders, "labels", labels).get(args[1]);
            case "getProcedures" -> List.of();
            default -> throw new AssertionError(method);
        }, DBSProcedureContainer.class);
        final DBSProcedure routine = proxy(DBSProcedure.class, (proxy, method, args) -> switch (method.getName()) {
            case "getParentObject" -> schema;
            case "getDataSource" -> source;
            case "getName" -> "calculate";
            case "getProcedureType" -> DBSProcedureType.FUNCTION;
            case "getParameters" -> List.of();
            case "getObjectDefinitionText" -> {
                sources.incrementAndGet();
                yield """
                    CREATE FUNCTION sales.calculate() RETURNS integer AS $$
                    BEGIN
                      -- hidden-host.example.org
                      RETURN (SELECT id FROM sales.orders WHERE note = 'knfmp_value');
                    END;
                    $$ LANGUAGE plpgsql;
                    """;
            }
            default -> throw new AssertionError(method);
        }, DBPScriptObject.class);
        final DBSSchema publicSchema = proxy(DBSSchema.class, (proxy, method, args) -> switch (method.getName()) {
            case "getName" -> "public";
            case "getDataSource" -> source;
            case "getParentObject" -> this.instance;
            case "getProcedures" -> List.of(this.taxFunction);
            case "getChildren" -> List.of(this.publicOrders);
            case "getChild" -> "orders".equals(args[1]) ? this.publicOrders : null;
            default -> throw new AssertionError(method);
        }, DBSProcedureContainer.class);
        final DBSTable publicOrders = simple(DBSTable.class,
            Map.of("getName", "orders", "getParentObject", publicSchema, "getDataSource", source));
        final DBSProcedure taxFunction = simple(DBSProcedure.class, Map.of(
            "getName", "tax_form_details_report", "getParentObject", publicSchema, "getDataSource", source,
            "getProcedureType", DBSProcedureType.FUNCTION, "getParameters", List.of(),
            "getObjectDefinitionText",
            "CREATE FUNCTION public.tax_form_details_report() RETURNS int AS $$ SELECT 1 $$ LANGUAGE SQL"),
            DBPScriptObject.class);
        final DBSInstance instance = proxy(DBSInstance.class, (proxy, method, args) -> switch (method.getName()) {
            case "getName" -> "test_catalog";
            case "getDataSource", "getParentObject" -> source;
            case "getChild" -> "public".equals(args[1]) ? publicSchema : null;
            default -> throw new AssertionError(method);
        }, DBSObjectContainer.class);

        MetadataContext context() {
            DBCExecutionContext execution = proxy(DBCExecutionContext.class, (proxy, method, args) ->
                switch (method.getName()) {
                    case "getDataSource" -> source;
                    case "getOwnerInstance", "getContextDefaults" -> null;
                    default -> throw new AssertionError(method);
                });
            return new MetadataContext(execution, routine);
        }

        MetadataContext databaseContext() {
            var execution = proxy(DBCExecutionContext.class, (proxy, method, args) -> switch (method.getName()) {
                case "getDataSource" -> source;
                case "getOwnerInstance" -> instance;
                case "getContextDefaults" -> null;
                default -> throw new AssertionError(method);
            });
            return new MetadataContext(execution, null);
        }

        private DBSEntity table(String name) {
            DBSEntityAttribute id = simple(DBSEntityAttribute.class,
                Map.of("getName", "id", "getTypeName", "int4"));
            DBSEntityAttributeRef ref = simple(DBSEntityAttributeRef.class, Map.of("getAttribute", id));
            DBSTableConstraint key = simple(DBSTableConstraint.class, Map.of(
                "getName", name + "_pk", "getConstraintType", DBSEntityConstraintType.PRIMARY_KEY,
                "getAttributeReferences", List.of(ref)));
            return proxy(DBSTable.class, (proxy, method, args) -> switch (method.getName()) {
                case "getName" -> name;
                case "getAttributes" -> {
                    tables.incrementAndGet();
                    yield List.of(id);
                }
                case "getConstraints" -> List.of(key);
                case "getAssociations" -> List.of();
                default -> throw new AssertionError(method);
            });
        }
    }

    private static <T> T simple(Class<T> primary, Map<String, Object> methods, Class<?>... extra) {
        return proxy(primary, (proxy, method, args) -> {
            if (!methods.containsKey(method.getName())) {
                throw new AssertionError(method);
            }
            return methods.get(method.getName());
        }, extra);
    }

    private static <T> T proxy(Class<T> primary, InvocationHandler handler, Class<?>... extra) {
        List<Class<?>> interfaces = new ArrayList<>(List.of(primary));
        interfaces.addAll(List.of(extra));
        return primary.cast(Proxy.newProxyInstance(primary.getClassLoader(),
            interfaces.toArray(Class<?>[]::new), handler));
    }
}
