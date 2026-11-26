package com.dbtools.dbeaver.ai.net;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.jkiss.dbeaver.model.runtime.DBRProgressMonitor;
import com.dbtools.dbeaver.ai.ctx.MetadataContext;
import com.dbtools.dbeaver.ai.ctx.MetadataRequest;
import com.dbtools.dbeaver.ai.prefs.PolicyResolver;
import com.dbtools.dbeaver.ai.sql.SqlRedactor;

/** Один ход чата, включая ограниченное число запросов к каталогу. */
public final class ChatWorkflow {
    public interface Interaction {
        boolean approve(List<MetadataRequest> requests);
        boolean preview(String payload);
        void started();
        void status(String message);
        void context(String text);
    }

    private final AiClient client;
    private final MetadataContext context;
    private final SqlRedactor redactor;
    private final boolean metadataEnabled;
    private final boolean automatic;
    private final boolean resolutionAllowsProfiles;
    private final Interaction ui;
    private final DBRProgressMonitor monitor;
    private final Set<MetadataRequest> attempted = new LinkedHashSet<>();
    private int metadataBudget;

    public ChatWorkflow(AiClient client, PolicyResolver.Resolution resolution, MetadataContext context,
                        boolean useMetadata, boolean automatic, Interaction ui, DBRProgressMonitor monitor) {
        this.client = client;
        this.context = context;
        this.redactor = new SqlRedactor(resolution.sensitiveTerms());
        this.metadataEnabled = useMetadata && resolution.isSendSchema() && context.canReadCatalog();
        this.automatic = automatic && resolution.allowsAutoApproval();
        this.resolutionAllowsProfiles = !resolution.isLocked();
        this.ui = ui;
        this.monitor = monitor;
    }

    public String run(String question, String maskedCode, List<MetadataRequest> initial,
                      List<ChatMessage> history, String previousMetadata) throws AiException {
        return run(question, maskedCode, initial, history, previousMetadata, "");
    }

    public String run(String question, String maskedCode, List<MetadataRequest> initial,
                      List<ChatMessage> history, String previousMetadata, String agentInstructions) throws AiException {
        int limit = client.getPolicy().getMaxContextChars();
        String agent = resolutionAllowsProfiles ? redactor.message(agentInstructions) : "";
        if (!metadataEnabled && !initial.isEmpty()) {
            ui.started();
            return context.canReadCatalog() ? "Для запроса объекта включите метаданные."
                : "Выберите подключённую базу в поле «Подключение» и повторите запрос.";
        }
        String code = clip(maskedCode, metadataEnabled ? limit / 2 : limit);
        metadataBudget = limit - code.length();
        StringBuilder metadata = new StringBuilder();
        if (metadataEnabled) {
            if (initial.isEmpty() && code.isBlank() && !previousMetadata.isBlank()) {
                String previous = clip(previousMetadata, metadataBudget);
                metadata.append(previous);
                metadataBudget -= previous.length();
            }
            MetadataContext.Batch batch = lookup(initial);
            if (batch.found() == 0 && batch.missing() > 0 && !monitor.isCanceled()) {
                ui.started();
                ui.context(batch.text());
                return "Плагин не получил объект из каталога выбранной базы. "
                    + "Проверьте подключение и имя объекта через кнопку «Каталог».\n\n" + batch.text().strip();
            }
            metadata.append(batch.text());
            List<MetadataRequest> dependencies = new ArrayList<>(batch.dependencies());
            if (!code.isBlank()) {
                dependencies.addAll(MetadataRequest.dependencies(code));
            }
            metadata.append(lookup(dependencies).text());
        }
        if (monitor.isCanceled()) {
            return null;
        }
        String user = compose(question, code, metadata.toString());
        if ((!code.isBlank() || (!automatic && !metadata.isEmpty())) && !ui.preview(preview(user, agent))) {
            return null;
        }
        ui.context(metadata.toString());
        ui.started();
        String note = !initial.isEmpty() && metadata.isEmpty()
            ? "Контекст указанных объектов недоступен или не подтверждён." : "";
        String finalInstruction = """
            Ответь на вопрос с учётом предоставленного контекста. Если чего-то не хватает,
            скажи об этом. Не запрашивай дополнительные метаданные. Не восстанавливай скрытые
            значения *****. У плагина нет доступа к строкам данных и выполнению SQL.
            """;
        for (int round = 0; !monitor.isCanceled(); round++) {
            boolean canRequest = metadataEnabled && round < MetadataRequest.MAX_MODEL_ROUNDS
                && attempted.size() < MetadataRequest.MAX_OBJECTS && metadataBudget > 64;
            List<ChatMessage> messages = new ArrayList<>();
            String configured = client.getPolicy().getSystemPrompt();
            String system = configured == null || configured.isBlank()
                ? "Ты помощник по SQL. Отвечай на языке пользователя." : redactor.text(configured);
            if (!agent.isBlank()) {
                system += "\n\n" + agent;
            }
            messages.add(ChatMessage.system(system + "\n\n"
                + (canRequest ? MetadataRequest.MODEL_INSTRUCTION : finalInstruction)
                + "\nНе восстанавливай скрытые значения *****. Строки данных и выполнение SQL недоступны."));
            messages.addAll(history);
            messages.add(ChatMessage.user(user + (note.isBlank() ? "" : "\n\n" + note)));
            trimHistory(messages);
            ui.status("Ожидание ответа модели…");
            String answer = client.chat(redactor.name(context.connectionName()), messages);
            if (monitor.isCanceled()) {
                return null;
            }
            List<MetadataRequest> requested = MetadataRequest.fromModel(answer);
            if (requested == null) {
                return answer;
            }
            if (!canRequest) {
                return "Модель запросила дополнительный контекст. Укажите нужный объект через @.";
            }
            MetadataContext.Batch batch = lookup(requested);
            String addition = batch.text();
            if (!addition.isBlank() && !automatic && !ui.preview(preview(compose(
                    question, code, metadata.toString() + addition), agent))) {
                addition = "";
            }
            metadata.append(addition);
            ui.context(metadata.toString());
            note = addition.isBlank() ? "Дополнительные метаданные недоступны или не подтверждены." : "";
            user = compose(question, code, metadata.toString());
        }
        return null;
    }

    private void trimHistory(List<ChatMessage> messages) {
        long estimated = 256;
        for (ChatMessage message : messages) {
            estimated += jsonBytes(message);
        }
        while (estimated > client.getPolicy().getMaxPayloadBytes() && messages.size() > 2) {
            estimated -= jsonBytes(messages.remove(1));
            if (messages.size() > 2 && ChatMessage.ASSISTANT.equals(messages.get(1).getRole())) {
                estimated -= jsonBytes(messages.remove(1));
            }
        }
    }

    private static int jsonBytes(ChatMessage message) {
        return 40 + com.dbtools.dbeaver.ai.json.MiniJson.quote(message.getContent())
            .getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
    }

    private MetadataContext.Batch lookup(List<MetadataRequest> requests) {
        List<MetadataRequest> pending = new ArrayList<>();
        for (MetadataRequest request : requests) {
            if (attempted.size() >= MetadataRequest.MAX_OBJECTS) {
                break;
            }
            if (attempted.add(request)) {
                pending.add(request);
            }
        }
        if (pending.isEmpty() || metadataBudget <= 64 || monitor.isCanceled()
                || (!automatic && !ui.approve(pending)) || monitor.isCanceled()) {
            return new MetadataContext.Batch("", List.of(), 0, 0);
        }
        ui.status("Загрузка метаданных · " + pending.size() + "…");
        MetadataContext.Batch batch = context.collect(pending, redactor, metadataBudget, monitor);
        metadataBudget -= batch.text().length();
        ui.status("Метаданные · получено " + batch.found() + ", недоступно " + batch.missing());
        return batch;
    }

    private static String compose(String question, String code, String metadata) {
        StringBuilder text = new StringBuilder(question);
        if (!code.isBlank()) {
            text.append("\n\n### Выделение SQL\n").append(code);
        }
        if (!metadata.isBlank()) {
            text.append("\n\n### Определения и структура объектов\n").append(metadata);
        }
        return text.toString();
    }

    private static String preview(String user, String agent) {
        return agent.isBlank() ? user : "### Инструкции агента и навыки\n" + agent + "\n\n### Сообщение\n" + user;
    }

    private static String clip(String text, int limit) {
        String notice = "\n[Код сокращён]";
        if (text == null) {
            return "";
        }
        return text.length() <= limit ? text : text.substring(0, limit - notice.length()) + notice;
    }
}
