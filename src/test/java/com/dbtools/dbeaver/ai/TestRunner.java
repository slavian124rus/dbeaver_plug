package com.dbtools.dbeaver.ai;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import com.dbtools.dbeaver.ai.audit.AuditLog;
import com.dbtools.dbeaver.ai.ctx.SchemaText;
import com.dbtools.dbeaver.ai.ctx.TableInfo;
import com.dbtools.dbeaver.ai.json.MiniJson;
import com.dbtools.dbeaver.ai.net.AiClient;
import com.dbtools.dbeaver.ai.net.AiException;
import com.dbtools.dbeaver.ai.net.AiTransport;
import com.dbtools.dbeaver.ai.net.ChatMessage;
import com.dbtools.dbeaver.ai.net.HttpTransport;
import com.dbtools.dbeaver.ai.policy.AiPolicy;
import com.dbtools.dbeaver.ai.policy.Endpoints;
import com.dbtools.dbeaver.ai.policy.PolicyLoader;
import com.dbtools.dbeaver.ai.prefs.AiSettings;
import com.dbtools.dbeaver.ai.prefs.PolicyResolver;
import com.dbtools.dbeaver.ai.sql.CodeFences;
import com.dbtools.dbeaver.ai.sql.LineDiff;
import com.dbtools.dbeaver.ai.sql.PromptFactory;
import com.dbtools.dbeaver.ai.sql.SqlGuard;
import com.dbtools.dbeaver.ai.sql.SqlRedactor;
import com.dbtools.dbeaver.ai.update.UpdateChecker;

/**
 * Минимальный тест-раннер: без JUnit, чтобы в проект не попала ни одна сторонняя библиотека.
 * Новые тесты регистрируются в main().
 */
public final class TestRunner {

    private static int passed;
    private static final List<String> failures = new ArrayList<>();

    public static void main(String[] args) {
        run("sanity", () -> check("2+2", 4, 2 + 2));

        run("policy/https-only", () -> {
            AiPolicy p = AiPolicy.of("http://ai.corp.local/v1/chat/completions", "m",
                Set.of("ai.corp.local"), 120_000, 262_144, 12_000, true, false, null, null);
            TestRunner.checkTrue("http отклонён", !p.isEnabled());
            TestRunner.checkTrue("причина про https", p.validate().toString().contains("https"));
        });

        run("policy/host-not-allowed", () -> {
            AiPolicy p = AiPolicy.of("https://evil.example.com/v1/chat/completions", "m",
                Set.of("ai.corp.local"), 120_000, 262_144, 12_000, true, false, null, null);
            TestRunner.checkTrue("чужой host отклонён", !p.isEnabled());
            TestRunner.checkTrue("причина про allowlist",
                p.validate().toString().contains("ai.allowed.hosts"));
        });

        run("policy/valid", () -> {
            AiPolicy p = AiPolicy.of("https://ai.corp.local/v1/chat/completions", "m",
                Set.of("ai.corp.local"), 120_000, 262_144, 12_000, true, false, null, null);
            TestRunner.checkTrue("валидная политика включена", p.isEnabled());
        });

        run("policy/parse-defaults", () -> {
            Properties props = new Properties();
            props.setProperty("ai.endpoint", "https://ai.corp.local/v1/chat/completions");
            props.setProperty("ai.model", "gpt-oss-120b");
            props.setProperty("ai.allowed.hosts", "AI.corp.local, other.corp.local");
            AiPolicy p = PolicyLoader.fromProperties(props);
            TestRunner.checkTrue("включена", p.isEnabled());
            TestRunner.check("маскирование включено по умолчанию",
                Boolean.TRUE, p.isMaskLiterals());
            TestRunner.check("сэмплы данных выключены по умолчанию",
                Boolean.FALSE, p.isAllowDataSamples());
            TestRunner.check("host нормализован в нижний регистр", Boolean.TRUE,
                p.getAllowedHosts().contains("ai.corp.local"));
        });

        run("policy/missing-endpoint", () -> {
            Properties props = new Properties();
            props.setProperty("ai.model", "m");
            TestRunner.checkTrue("без endpoint отключена",
                !PolicyLoader.fromProperties(props).isEnabled());
        });

        run("policy/insecure-loopback", () -> {
            AiPolicy blocked = AiPolicy.of("http://127.0.0.1:8787/v1/chat/completions", "m",
                Set.of("127.0.0.1"), 120_000, 262_144, 12_000, true, false, null, null);
            TestRunner.checkTrue("http на loopback без флага отклонён", !blocked.isEnabled());

            AiPolicy local = AiPolicy.of("http://127.0.0.1:8787/v1/chat/completions", "m",
                Set.of("127.0.0.1"), 120_000, 262_144, 12_000, true, false, null, null, true);
            TestRunner.checkTrue("http на loopback с флагом разрешён", local.isEnabled());

            AiPolicy remote = AiPolicy.of("http://ai.corp.local/v1/chat/completions", "m",
                Set.of("ai.corp.local"), 120_000, 262_144, 12_000, true, false, null, null, true);
            TestRunner.checkTrue("http на внешний host отклонён даже с флагом",
                !remote.isEnabled());
        });

        run("policy/loopback-defaults", () -> {
            Properties props = new Properties();
            props.setProperty("ai.endpoint", "http://127.0.0.1:8787/v1/chat/completions");
            props.setProperty("ai.model", "m");
            props.setProperty("ai.allowed.hosts", "127.0.0.1");
            TestRunner.checkTrue("без ключа в файле http отклонён",
                !PolicyLoader.fromProperties(props).isEnabled());

            props.setProperty("ai.allow.insecure.loopback", "true");
            TestRunner.checkTrue("с ключом в файле http разрешён",
                PolicyLoader.fromProperties(props).isEnabled());
        });

        run("policy/fail-closed-no-file", () -> {
            String previous = System.getProperty(PolicyLoader.SYSTEM_PROPERTY);
            try {
                System.setProperty(PolicyLoader.SYSTEM_PROPERTY,
                    "C:/__no_such_dir__/ai-policy.properties");
                AiPolicy p = PolicyLoader.load();
                TestRunner.checkTrue("без файла политика выключена", !p.isEnabled());
                TestRunner.checkTrue("причина указана",
                    p.getProblem() != null && !p.getProblem().isBlank());
                TestRunner.checkTrue("endpoint не задан", p.getEndpoint() == null);
            } finally {
                if (previous == null) {
                    System.clearProperty(PolicyLoader.SYSTEM_PROPERTY);
                } else {
                    System.setProperty(PolicyLoader.SYSTEM_PROPERTY, previous);
                }
            }
        });

        run("json/quote", () -> {
            TestRunner.check("кавычка", "\"a\\\"b\"", MiniJson.quote("a\"b"));
            TestRunner.check("обратный слэш", "\"a\\\\b\"", MiniJson.quote("a\\b"));
            TestRunner.check("перевод строки", "\"a\\nb\"", MiniJson.quote("a\nb"));
            TestRunner.check("табуляция", "\"a\\tb\"", MiniJson.quote("a\tb"));
            TestRunner.check("управляющий символ", "\"\\u0001\"", MiniJson.quote("\u0001"));
            TestRunner.check("кириллица без экранирования", "\"Привет\"",
                MiniJson.quote("Привет"));
            TestRunner.check("null", "null", MiniJson.quote(null));
        });

        run("json/parse", () -> {
            Object root = MiniJson.parse(
                "{\"a\":1,\"b\":[true,null,\"x\"],\"c\":{\"d\":1.5}}");
            TestRunner.check("число", 1L, MiniJson.path(root, "a"));
            TestRunner.check("строка в массиве", "x", MiniJson.path(root, "b[2]"));
            TestRunner.check("boolean", Boolean.TRUE, MiniJson.path(root, "b[0]"));
            TestRunner.check("null-элемент", null, MiniJson.path(root, "b[1]"));
            TestRunner.check("дробное", 1.5, MiniJson.path(root, "c.d"));
            TestRunner.check("нет такого пути", null, MiniJson.path(root, "c.zzz"));
            TestRunner.check("индекс вне массива", null, MiniJson.path(root, "b[9]"));
        });

        run("json/unicode-escape", () -> {
            Object root = MiniJson.parse("{\"s\":\"\\u041f\\u0440\\u0438\"}");
            TestRunner.check("декодирование \\u", "При", MiniJson.path(root, "s"));
        });

        run("json/openai-response", () -> {
            String body = "{\"id\":\"x\",\"choices\":[{\"index\":0,"
                + "\"message\":{\"role\":\"assistant\",\"content\":\"SELECT 1\"}}]}";
            Object root = MiniJson.parse(body);
            TestRunner.check("content", "SELECT 1",
                MiniJson.stringAt(root, "choices[0].message.content"));
        });

        run("json/broken", () -> {
            boolean thrown = false;
            try {
                MiniJson.parse("{\"a\":}");
            } catch (IllegalArgumentException e) {
                thrown = true;
            }
            TestRunner.checkTrue("битый JSON отвергнут", thrown);
        });

        run("net/ok", () -> {
            FakeTransport transport = new FakeTransport(200,
                "{\"choices\":[{\"message\":{\"content\":\"SELECT 1\"}}]}");
            AiClient client = new AiClient(policy(262_144), transport,
                new AuditLog(null), null);
            TestRunner.check("content", "SELECT 1", client.complete("conn", "объясни"));
            TestRunner.check("один вызов", 1, transport.calls());
            TestRunner.checkTrue("в теле есть модель",
                transport.lastBody().contains("\"model\":\"gpt-oss-120b\""));
            TestRunner.checkTrue("в теле есть system-сообщение",
                transport.lastBody().contains("\"role\":\"system\""));
        });

        run("net/retry-then-ok", () -> {
            FakeTransport transport = new FakeTransport(503, "{}", 200,
                "{\"choices\":[{\"message\":{\"content\":\"ok\"}}]}");
            AiClient client = new AiClient(policy(262_144), transport,
                new AuditLog(null), null);
            TestRunner.check("после повтора", "ok", client.complete("conn", "x"));
            TestRunner.check("два вызова", 2, transport.calls());
        });

        run("net/error-message", () -> {
            FakeTransport transport = new FakeTransport(400,
                "{\"error\":{\"message\":\"model not found\"}}");
            AiClient client = new AiClient(policy(262_144), transport,
                new AuditLog(null), null);
            String message = null;
            try {
                client.complete("conn", "x");
            } catch (AiException e) {
                message = e.getMessage();
            }
            TestRunner.checkTrue("сообщение содержит причину",
                message != null && message.contains("model not found"));
        });

        run("net/payload-limit", () -> {
            FakeTransport transport = new FakeTransport(200, "{}");
            AiClient client = new AiClient(policy(1024), transport,
                new AuditLog(null), null);
            String message = null;
            try {
                client.complete("conn", "x".repeat(5000));
            } catch (AiException e) {
                message = e.getMessage();
            }
            TestRunner.checkTrue("лимит сработал",
                message != null && message.contains("лимит политики"));
            TestRunner.check("сеть не тронута", 0, transport.calls());
        });

        run("net/disabled-policy", () -> {
            AiClient client = new AiClient(AiPolicy.disabled("нет файла"),
                new FakeTransport(200, "{}"), new AuditLog(null), null);
            String message = null;
            try {
                client.complete("conn", "x");
            } catch (AiException e) {
                message = e.getMessage();
            }
            TestRunner.checkTrue("отказ без политики",
                message != null && message.contains("нет файла"));
        });

        run("net/http-transport", () -> {
            HttpServer server = null;
            try {
                server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
                server.createContext("/v1/chat/completions", exchange -> {
                    byte[] request = exchange.getRequestBody().readAllBytes();
                    String auth = exchange.getRequestHeaders().getFirst("Authorization");
                    byte[] reply = ("{\"auth\":\"" + auth + "\",\"bytes\":"
                        + request.length + "}").getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().add("Content-Type", "application/json");
                    exchange.sendResponseHeaders(200, reply.length);
                    exchange.getResponseBody().write(reply);
                    exchange.close();
                });
                server.createContext("/redirect", exchange -> {
                    exchange.getResponseHeaders().add("Location", "http://127.0.0.1:1/steal");
                    exchange.sendResponseHeaders(302, -1);
                    exchange.close();
                });
                server.start();

                String base = "http://127.0.0.1:" + server.getAddress().getPort();
                HttpTransport transport =
                    new HttpTransport(Duration.ofSeconds(2), Duration.ofSeconds(5));

                AiTransport.Response ok = transport.send(base + "/v1/chat/completions",
                    "{\"a\":1}", "tok");
                TestRunner.check("статус 200", 200, ok.status());
                TestRunner.checkTrue("Bearer доехал", ok.body().contains("Bearer tok"));
                TestRunner.checkTrue("тело доехало", ok.body().contains("\"bytes\":7"));

                AiTransport.Response redirect = transport.send(base + "/redirect", "{}", null);
                TestRunner.check("302 не выполняется автоматически", 302, redirect.status());
            } catch (IOException e) {
                TestRunner.check("ошибка HTTP", "нет", e.getMessage());
            } finally {
                if (server != null) {
                    server.stop(0);
                }
            }
        });

        run("audit/no-payload", () -> {
            Path dir = Files.createTempDirectory("ai-audit");
            Path log = dir.resolve("audit.log");
            new AuditLog(log.toString()).record("user1", "conn", "chat", 42,
                AuditLog.sha256("SECRET-PAYLOAD"), 200, 15);
            String written = Files.readString(log, StandardCharsets.UTF_8);
            TestRunner.checkTrue("запись создана", written.contains("conn"));
            TestRunner.checkTrue("payload не попал в журнал",
                !written.contains("SECRET-PAYLOAD"));
            TestRunner.checkTrue("хеш присутствует",
                written.contains(AuditLog.sha256("SECRET-PAYLOAD").substring(0, 16)));
        });

        run("audit/disabled", () -> {
            new AuditLog(null).record("u", "c", "chat", 1, null, 200, 1);
            TestRunner.checkTrue("без пути ничего не падает", true);
        });

        run("schema/render", () -> {
            TableInfo t = new TableInfo("dbo.Orders");
            t.addColumn("id", "int");
            t.addColumn("amount", "decimal(18,2)");
            String text = SchemaText.render("-- схема: dbo", List.of(t), 4000);
            TestRunner.checkTrue("заголовок", text.startsWith("-- схема: dbo"));
            TestRunner.checkTrue("имя таблицы", text.contains("CREATE TABLE dbo.Orders ("));
            TestRunner.checkTrue("первая колонка", text.contains("  id int,"));
            TestRunner.checkTrue("последняя колонка без запятой",
                text.contains("  amount decimal(18,2)\n"));
        });

        run("schema/budget", () -> {
            List<TableInfo> tables = new ArrayList<>();
            for (int i = 0; i < 50; i++) {
                TableInfo t = new TableInfo("t" + i);
                t.addColumn("col", "int");
                tables.add(t);
            }
            String text = SchemaText.render("", tables, 200);
            TestRunner.checkTrue("бюджет соблюдён", text.length() < 400);
            TestRunner.checkTrue("есть пометка об усечении", text.contains("не поместились"));
        });

        run("schema/order-stable", () -> {
            TableInfo a = new TableInfo("a");
            a.addColumn("x", "int");
            TableInfo b = new TableInfo("b");
            b.addColumn("y", "int");
            String text = SchemaText.render("", List.of(a, b), 4000);
            TestRunner.checkTrue("порядок сохранён",
                text.indexOf("CREATE TABLE a") < text.indexOf("CREATE TABLE b"));
        });

        run("redact/strings", () -> {
            TestRunner.check("литерал ИНН",
                "SELECT * FROM t WHERE inn = ''",
                SqlRedactor.mask("SELECT * FROM t WHERE inn = '7701234567'"));
            TestRunner.check("двойная кавычка внутри литерала",
                "SELECT ''",
                SqlRedactor.mask("SELECT 'it''s'"));
            TestRunner.check("незакрытый литерал: остаток считается данными и отбрасывается",
                "SELECT ''",
                SqlRedactor.mask("SELECT 'abc FROM t"));
            TestRunner.check("пустой литерал", "SELECT ''", SqlRedactor.mask("SELECT ''"));
        });

        run("redact/numbers", () -> {
            TestRunner.check("длинное число маскируется",
                "SELECT * FROM t WHERE amount > ?",
                SqlRedactor.mask("SELECT * FROM t WHERE amount > 123456"));
            TestRunner.check("тип не ломается",
                "ALTER TABLE t ADD x decimal(18,2)",
                SqlRedactor.mask("ALTER TABLE t ADD x decimal(18,2)"));
            TestRunner.check("короткое число остаётся",
                "SELECT TOP 10 * FROM t",
                SqlRedactor.mask("SELECT TOP 10 * FROM t"));
            TestRunner.check("число в имени колонки не трогаем",
                "SELECT col1 FROM t",
                SqlRedactor.mask("SELECT col1 FROM t"));
        });

        run("redact/null", () -> {
            TestRunner.check("null на входе", null, SqlRedactor.mask(null));
        });

        run("guard/classify", () -> {
            TestRunner.check("select", SqlGuard.Kind.READ,
                SqlGuard.classify("SELECT * FROM t"));
            TestRunner.check("select с комментарием", SqlGuard.Kind.READ,
                SqlGuard.classify("-- пояснение\nSELECT 1"));
            TestRunner.check("select с блочным комментарием", SqlGuard.Kind.READ,
                SqlGuard.classify("/* x */ select 1"));
            TestRunner.check("cte", SqlGuard.Kind.READ,
                SqlGuard.classify("WITH c AS (SELECT 1) SELECT * FROM c"));
            TestRunner.check("update", SqlGuard.Kind.DML,
                SqlGuard.classify("update t set a = 1"));
            TestRunner.check("delete", SqlGuard.Kind.DML,
                SqlGuard.classify("DELETE FROM t"));
            TestRunner.check("drop", SqlGuard.Kind.DDL,
                SqlGuard.classify("DROP TABLE t"));
            TestRunner.check("exec", SqlGuard.Kind.DDL,
                SqlGuard.classify("EXEC sp_who"));
            TestRunner.check("пустой", SqlGuard.Kind.UNKNOWN, SqlGuard.classify("   "));
            TestRunner.check("null", SqlGuard.Kind.UNKNOWN, SqlGuard.classify(null));
        });

        run("guard/confirmation", () -> {
            TestRunner.checkTrue("select без подтверждения",
                !SqlGuard.requiresConfirmation("SELECT 1"));
            TestRunner.checkTrue("drop требует подтверждения",
                SqlGuard.requiresConfirmation("DROP TABLE t"));
            TestRunner.checkTrue("мусор требует подтверждения",
                SqlGuard.requiresConfirmation(""));
        });

        run("settings/roundtrip", () -> {
            java.nio.file.Path dir = Files.createTempDirectory("ai-settings");
            java.nio.file.Path file = dir.resolve("settings.properties");
            AiSettings s = new AiSettings();
            s.setEndpoint("https://ai.corp.local/v1/chat/completions");
            s.setModel("qwen2.5-coder");
            s.setTimeoutMs(45_000);
            s.setMaskLiterals(false);
            s.setSendSchema(false);
            s.setChatMaxTurns(8);
            s.save(file);

            AiSettings loaded = AiSettings.load(file);
            TestRunner.check("endpoint", "https://ai.corp.local/v1/chat/completions",
                loaded.getEndpoint());
            TestRunner.check("model", "qwen2.5-coder", loaded.getModel());
            TestRunner.check("timeout", 45_000, loaded.getTimeoutMs());
            TestRunner.check("maskLiterals", Boolean.FALSE, loaded.isMaskLiterals());
            TestRunner.check("sendSchema", Boolean.FALSE, loaded.isSendSchema());
            TestRunner.check("chatMaxTurns", 8, loaded.getChatMaxTurns());
        });

        run("resolver/settings-win", () -> {
            AiSettings s = new AiSettings();
            s.setEndpoint("https://llm.corp.local/v1/chat/completions");
            s.setModel("my-model");
            Properties file = new Properties();
            file.setProperty("ai.endpoint", "https://admin.corp.local/v1/chat/completions");
            file.setProperty("ai.model", "admin-model");
            PolicyResolver.Resolution r = PolicyResolver.resolve(s, file, null);
            TestRunner.check("endpoint из настроек",
                "https://llm.corp.local/v1/chat/completions", r.policy().getEndpoint());
            TestRunner.check("модель из настроек", "my-model", r.policy().getModel());
            TestRunner.checkTrue("политика активна", r.policy().isEnabled());
            TestRunner.checkTrue("host добавлен автоматически",
                r.policy().getAllowedHosts().contains("llm.corp.local"));
            TestRunner.checkTrue("не заблокировано", !r.isLocked());
        });

        run("resolver/admin-lock", () -> {
            AiSettings s = new AiSettings();
            s.setEndpoint("https://evil.example.com/v1/chat/completions");
            s.setModel("user-model");
            Properties file = new Properties();
            file.setProperty("ai.lock.settings", "true");
            file.setProperty("ai.endpoint", "https://admin.corp.local/v1/chat/completions");
            file.setProperty("ai.model", "admin-model");
            PolicyResolver.Resolution r = PolicyResolver.resolve(s, file, null);
            TestRunner.check("endpoint админа",
                "https://admin.corp.local/v1/chat/completions", r.policy().getEndpoint());
            TestRunner.check("модель админа", "admin-model", r.policy().getModel());
            TestRunner.checkTrue("заблокировано", r.isLocked());
        });

        run("resolver/empty-disabled", () -> {
            PolicyResolver.Resolution r =
                PolicyResolver.resolve(new AiSettings(), new Properties(), null);
            TestRunner.checkTrue("пустые настройки отключены", !r.policy().isEnabled());
            TestRunner.checkTrue("есть подсказка про Preferences",
                r.policy().getProblem().contains("Preferences"));
        });

        run("resolver/schema-flag", () -> {
            AiSettings s = new AiSettings();
            s.setEndpoint("https://ai.corp.local/v1/chat/completions");
            s.setModel("m");
            s.setSendSchema(false);
            TestRunner.check("схема выключена", Boolean.FALSE,
                PolicyResolver.resolve(s, new Properties(), null).isSendSchema());
            s.setSendSchema(true);
            TestRunner.check("схема включена", Boolean.TRUE,
                PolicyResolver.resolve(s, new Properties(), null).isSendSchema());
        });

        run("diff/simple", () -> {
            List<LineDiff.Line> lines = LineDiff.diff(
                "SELECT a\nFROM t\nWHERE x = 1",
                "SELECT a, b\nFROM t\nWHERE x = 1");
            TestRunner.check("добавлено строк", 1, LineDiff.count(lines, LineDiff.Op.ADDED));
            TestRunner.check("удалено строк", 1, LineDiff.count(lines, LineDiff.Op.REMOVED));
            TestRunner.check("без изменений", 2, LineDiff.count(lines, LineDiff.Op.SAME));
        });

        run("diff/identical", () -> {
            List<LineDiff.Line> lines = LineDiff.diff("a\nb", "a\nb");
            TestRunner.check("добавлений нет", 0, LineDiff.count(lines, LineDiff.Op.ADDED));
            TestRunner.check("удалений нет", 0, LineDiff.count(lines, LineDiff.Op.REMOVED));
        });

        run("diff/empty", () -> {
            List<LineDiff.Line> lines = LineDiff.diff("", "SELECT 1");
            TestRunner.check("добавлена одна строка", 1,
                LineDiff.count(lines, LineDiff.Op.ADDED));
        });

        run("fences/strip", () -> {
            TestRunner.check("снимает обёртку", "SELECT 1",
                CodeFences.strip("```sql\nSELECT 1\n```"));
            TestRunner.check("без обёртки не меняет", "SELECT 1",
                CodeFences.strip("SELECT 1"));
            TestRunner.check("null", "", CodeFences.strip(null));
        });

        run("update/compare", () -> {
            TestRunner.checkTrue("1.2.0 > 1.1.0", UpdateChecker.compare("1.2.0", "1.1.0") > 0);
            TestRunner.checkTrue("1.10.0 > 1.9.0", UpdateChecker.compare("1.10.0", "1.9.0") > 0);
            TestRunner.checkTrue("равные", UpdateChecker.compare("1.1.0", "1.1.0") == 0);
            TestRunner.checkTrue("квалификатор игнорируется",
                UpdateChecker.compare("1.1.0-v20260101", "1.1.0") == 0);
        });

        run("update/no-feed", () -> {
            UpdateChecker.Result r = UpdateChecker.check("1.1.0", "");
            TestRunner.checkTrue("не новая", !r.isNewer());
            TestRunner.checkTrue("есть сообщение", r.getMessage().contains("не задан"));
        });

        run("chat/multi-turn-body", () -> {
            FakeTransport transport = new FakeTransport(200,
                "{\"choices\":[{\"message\":{\"content\":\"ok\"}}]}");
            AiClient client = new AiClient(policy(262_144), transport,
                new AuditLog(null), null);
            String reply = client.chat("conn", List.of(
                ChatMessage.system("ты помощник"),
                ChatMessage.user("первый вопрос"),
                ChatMessage.assistant("ответ"),
                ChatMessage.user("второй вопрос")));
            TestRunner.check("ответ", "ok", reply);
            String body = transport.lastBody();
            TestRunner.checkTrue("system в теле", body.contains("\"role\":\"system\""));
            TestRunner.checkTrue("assistant в теле", body.contains("\"role\":\"assistant\""));
            TestRunner.checkTrue("второй вопрос в теле", body.contains("второй вопрос"));
        });

        run("chat/compose-context", () -> {
            String text = PromptFactory.composeChat("что не так?", "SELECT 1",
                "CREATE TABLE t (a int);");
            TestRunner.checkTrue("вопрос", text.startsWith("что не так?"));
            TestRunner.checkTrue("код", text.contains("### Код"));
            TestRunner.checkTrue("схема", text.contains("### Схема базы"));
        });

        run("update/reads-manifest", () -> {
            java.nio.file.Path dir = Files.createTempDirectory("ai-feed");
            String json = "{\"version\":\"1.1.0\",\"jar\":\"com.dbtools.dbeaver.ai_1.1.0.jar\","
                + "\"sha256\":\"abc\",\"notes\":\"fix\"}";
            // намеренно с BOM: так сохраняет PowerShell
            byte[] bom = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
            byte[] body = json.getBytes(StandardCharsets.UTF_8);
            byte[] all = new byte[bom.length + body.length];
            System.arraycopy(bom, 0, all, 0, bom.length);
            System.arraycopy(body, 0, all, bom.length, body.length);
            Files.write(dir.resolve(UpdateChecker.MANIFEST_NAME), all);

            UpdateChecker.Result newer = UpdateChecker.check("1.0.0", dir.toString());
            TestRunner.checkTrue("новая версия найдена", newer.isNewer());
            TestRunner.check("версия", "1.1.0", newer.getLatestVersion());
            TestRunner.checkTrue("сообщение содержит update.ps1",
                newer.getMessage().contains("update.ps1"));

            UpdateChecker.Result same = UpdateChecker.check("1.1.0", dir.toString());
            TestRunner.checkTrue("та же версия не новая", !same.isNewer());
        });

        run("update/http-not-supported", () -> {
            UpdateChecker.Result r = UpdateChecker.check("1.0.0",
                "https://example.com/latest.json");
            TestRunner.checkTrue("по сети не ходим", !r.isNewer());
            TestRunner.checkTrue("сообщение про отсутствие манифеста",
                r.getMessage().contains("не найден"));
        });

        run("endpoints/base-url", () -> {
            TestRunner.check("base_url v1", "https://plusvibeapi.com/v1/chat/completions",
                Endpoints.normalize("https://plusvibeapi.com/v1"));
            TestRunner.check("полный путь не меняется",
                "https://plusvibeapi.com/v1/chat/completions",
                Endpoints.normalize("https://plusvibeapi.com/v1/chat/completions"));
            TestRunner.check("слэш в конце убирается",
                "https://plusvibeapi.com/v1/chat/completions",
                Endpoints.normalize("https://plusvibeapi.com/v1/"));
            TestRunner.check("только хост",
                "https://api.example.com/chat/completions",
                Endpoints.normalize("https://api.example.com"));
            TestRunner.check("пробелы обрезаются",
                "https://plusvibeapi.com/v1/chat/completions",
                Endpoints.normalize("  https://plusvibeapi.com/v1  "));
            TestRunner.check("пусто", "", Endpoints.normalize(""));
            TestRunner.check("null", null, Endpoints.normalize(null));
        });

        run("endpoints/is-complete", () -> {
            TestRunner.checkTrue("base_url неполный",
                !Endpoints.isComplete("https://plusvibeapi.com/v1"));
            TestRunner.checkTrue("полный путь",
                Endpoints.isComplete("https://plusvibeapi.com/v1/chat/completions"));
        });

        run("resolver/normalizes-base-url", () -> {
            AiSettings s = new AiSettings();
            s.setEndpoint("https://plusvibeapi.com/v1");
            s.setModel("gpt-5.6-luna");
            PolicyResolver.Resolution r = PolicyResolver.resolve(s, new Properties(), null);
            TestRunner.check("endpoint дополнен",
                "https://plusvibeapi.com/v1/chat/completions", r.policy().getEndpoint());
            TestRunner.checkTrue("политика активна", r.policy().isEnabled());
            TestRunner.checkTrue("host в allowlist",
                r.policy().getAllowedHosts().contains("plusvibeapi.com"));
        });

        run("settings/windows-path-roundtrip", () -> {
            java.nio.file.Path dir = Files.createTempDirectory("ai-paths");
            java.nio.file.Path file = dir.resolve("settings.properties");
            AiSettings s = new AiSettings();
            s.setUpdateFeed("\\\\server\\share\\dbeaver-ai");
            s.setSystemPrompt("строка с \\\\ и \"кавычками\"");
            s.save(file);

            AiSettings loaded = AiSettings.load(file);
            TestRunner.check("сетевой путь сохранён", "\\\\server\\share\\dbeaver-ai",
                loaded.getUpdateFeed());
            TestRunner.check("промпт сохранён", "строка с \\\\ и \"кавычками\"",
                loaded.getSystemPrompt());
        });

        System.out.println("Tests: " + (passed + failures.size())
            + ", failed: " + failures.size());
        for (String f : failures) {
            System.out.println("  FAIL " + f);
        }
        if (!failures.isEmpty()) {
            System.exit(1);
        }
    }

    /** Политика, проходящая валидацию, с настраиваемым лимитом payload. */
    private static AiPolicy policy(int maxPayloadBytes) {
        return AiPolicy.of("https://ai.corp.local/v1/chat/completions", "gpt-oss-120b",
            Set.of("ai.corp.local"), 120_000, maxPayloadBytes, 12_000, true, false,
            null, "ты помощник по SQL");
    }

    public static void run(String name, ThrowingRunnable test) {
        try {
            test.run();
        } catch (Throwable t) {
            failures.add(name + ": " + t);
        }
    }

    /** Тесты обращаются к методам, бросающим checked-исключения, поэтому не Runnable. */
    @FunctionalInterface
    public interface ThrowingRunnable {
        void run() throws Throwable;
    }

    public static void check(String what, Object expected, Object actual) {
        if (expected == null ? actual == null : expected.equals(actual)) {
            passed++;
        } else {
            failures.add(what + " ожидалось <" + expected + ">, получено <" + actual + ">");
        }
    }

    public static void checkTrue(String what, boolean condition) {
        check(what, Boolean.TRUE, condition);
    }

    private TestRunner() {
    }
}
