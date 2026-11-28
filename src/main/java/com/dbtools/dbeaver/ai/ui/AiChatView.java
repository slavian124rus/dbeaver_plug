package com.dbtools.dbeaver.ai.ui;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.core.runtime.jobs.IJobChangeEvent;
import org.eclipse.core.runtime.jobs.JobChangeAdapter;
import org.eclipse.jface.action.Action;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.jface.resource.JFaceResources;
import org.eclipse.jface.window.Window;
import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Combo;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.ProgressBar;
import org.eclipse.swt.widgets.TabFolder;
import org.eclipse.swt.widgets.TabItem;
import org.eclipse.swt.widgets.Text;
import org.eclipse.ui.IEditorPart;
import org.eclipse.ui.IWorkbenchPage;
import org.eclipse.ui.PartInitException;
import org.eclipse.ui.PlatformUI;
import org.eclipse.ui.part.ViewPart;
import org.jkiss.dbeaver.model.DBPContextProvider;
import org.jkiss.dbeaver.model.navigator.DBNDatabaseNode;
import org.jkiss.dbeaver.model.runtime.DefaultProgressMonitor;
import org.jkiss.dbeaver.model.struct.DBSObject;
import org.jkiss.dbeaver.ui.editors.sql.SQLEditor;
import com.dbtools.dbeaver.ai.AiService;
import com.dbtools.dbeaver.ai.AiVersion;
import com.dbtools.dbeaver.ai.audit.AuditLog;
import com.dbtools.dbeaver.ai.ctx.EditorContext;
import com.dbtools.dbeaver.ai.ctx.MetadataContext;
import com.dbtools.dbeaver.ai.ctx.MetadataRequest;
import com.dbtools.dbeaver.ai.net.ChatContext;
import com.dbtools.dbeaver.ai.net.ChatHistory;
import com.dbtools.dbeaver.ai.net.ChatMessage;
import com.dbtools.dbeaver.ai.net.ChatWorkflow;
import com.dbtools.dbeaver.ai.prefs.AiSettings;
import com.dbtools.dbeaver.ai.prefs.AgentCatalog;
import com.dbtools.dbeaver.ai.prefs.ModelProfile;
import com.dbtools.dbeaver.ai.sql.SqlRedactor;
import com.dbtools.dbeaver.ai.update.UpdateChecker;

/** Чат, локальная история и подтверждения запросов структуры. */
public final class AiChatView extends ViewPart {
    public static final String ID = "com.dbtools.dbeaver.ai.view.chat";
    private final ChatHistory repository = new ChatHistory(AiSettings.defaultPath()
        .toAbsolutePath().resolveSibling("dialogs"));
    private final List<ChatHistory.Dialog> dialogs = new ArrayList<>();
    private ChatHistory.Dialog active;
    private MetadataContext pinnedContext;
    private final Map<ChatHistory.Dialog, Job> pending = new LinkedHashMap<>();
    private final Map<ChatHistory.Dialog, String> activity = new LinkedHashMap<>();
    private final Object approvalLock = new Object();
    private String storageProblem = "";
    private ChatTranscript transcript;
    private ChatHistoryPanel history;
    private TabFolder tabs;
    private Label title;
    private Label status;
    private Text input;
    private Button attachCode;
    private Button addObject;
    private Button selectSource;
    private Button viewContext;
    private Button settings;
    private Button send;
    private Button stop;
    private Combo approval;
    private Combo agentSelector;
    private Combo modelSelector;
    private Label contextUsage;
    private ProgressBar contextBar;
    private Button compact;
    private List<AgentCatalog.Agent> availableAgents = List.of();
    private List<ModelProfile> availableModels = List.of();
    private AiService selectorService;

    @Override
    public void createPartControl(Composite parent) {
        parent.setLayout(layout(1, 8));
        Composite header = row(parent, 3);
        Label brand = new Label(header, SWT.NONE);
        brand.setText("SQL Assistant");
        brand.setFont(JFaceResources.getHeaderFont());
        brand.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        button(header, "Новый диалог", this::newDialog);
        settings = button(header, "Настройки", this::openPreferences);
        createContextToolbar(parent);

        tabs = new TabFolder(parent, SWT.NONE);
        tabs.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        createChatTab();
        createHistoryTab();
        tabs.addListener(SWT.Selection, event -> refreshHistory());
        getViewSite().getActionBars().getMenuManager().add(new Action("Проверить маскирование SQL") {
            @Override
            public void run() {
                showMaskedSql();
            }
        });
        getViewSite().getActionBars().getMenuManager().add(new Action("Использовать активный SQL-редактор") {
            @Override
            public void run() {
                pinnedContext = null;
                refreshControls();
            }
        });
        getViewSite().getActionBars().getMenuManager().add(new Action(
                "Проверить обновления") {
            @Override
            public void run() {
                checkUpdates();
            }
        });

        try {
            dialogs.addAll(repository.load());
        } catch (IOException e) {
            storageProblem = "История недоступна";
        }
        active = dialogs.isEmpty() ? draftFor(AiService.getInstance().agents().initialAgent(), "") : dialogs.get(0);
        refreshSelectors();
        refreshHistory();
        render();
        refreshControls();
    }

    private void createChatTab() {
        Composite panel = tab("Диалог");
        Composite conversation = row(panel, 1);
        title = new Label(conversation, SWT.NONE);
        title.setFont(JFaceResources.getBannerFont());
        title.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        transcript = new ChatTranscript(panel);
        transcript.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));

        input = new Text(panel, SWT.BORDER | SWT.MULTI | SWT.V_SCROLL | SWT.WRAP);
        GridData composer = new GridData(SWT.FILL, SWT.CENTER, true, false);
        composer.heightHint = 76;
        input.setLayoutData(composer);
        panel.addListener(SWT.Resize, event -> {
            int height = panel.getClientArea().height < 330 ? 40 : 76;
            if (height != composer.heightHint) {
                composer.heightHint = height;
                input.requestLayout();
            }
        });
        input.setMessage("Спросите о SQL или укажите @схема.функция");
        input.addListener(SWT.KeyDown, event -> {
            if ((event.keyCode == SWT.CR || event.keyCode == SWT.KEYPAD_CR)
                    && (event.stateMask & SWT.CTRL) != 0) {
                event.doit = false;
                send();
            }
        });
        input.addModifyListener(event -> refreshControls());

        Composite selectors = row(panel, 2);
        agentSelector = new Combo(selectors, SWT.READ_ONLY | SWT.DROP_DOWN);
        agentSelector.setLayoutData(new GridData(136, SWT.DEFAULT));
        agentSelector.setToolTipText("Агент для следующего запроса");
        agentSelector.addListener(SWT.Selection, event -> changeAgent());
        modelSelector = new Combo(selectors, SWT.READ_ONLY | SWT.DROP_DOWN);
        GridData modelWidth = new GridData(SWT.FILL, SWT.CENTER, true, false);
        modelWidth.widthHint = 150;
        modelSelector.setLayoutData(modelWidth);
        modelSelector.setToolTipText("Модель для следующего запроса");
        modelSelector.addListener(SWT.Selection, event -> {
            int index = modelSelector.getSelectionIndex();
            if (index >= 0) {
                active.setModelProfileId(index == 0 ? "" : availableModels.get(index - 1).id());
                saveDialog(active);
                refreshControls();
            }
        });

        Composite actions = row(panel, 4);
        approval = new Combo(actions, SWT.DROP_DOWN | SWT.READ_ONLY);
        approval.setItems("Вручную", "Автоподтверждение", "Без метаданных");
        approval.select(0);
        approval.setToolTipText("Подтверждение запросов к каталогу текущего соединения");
        approval.addListener(SWT.Selection, event -> refreshControls());
        Label spacer = new Label(actions, SWT.NONE);
        spacer.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        stop = button(actions, "Стоп", () -> {
            Job task = pending.get(active);
            if (task != null) {
                task.cancel();
                updateActivity(active, "Остановка…");
            }
        });
        send = button(actions, "Отправить", this::send);
        send.setToolTipText("Ctrl+Enter");
        status = new Label(panel, SWT.WRAP);
        status.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
    }

    private void createContextToolbar(Composite parent) {
        Composite usage = row(parent, 3);
        contextUsage = new Label(usage, SWT.NONE);
        contextUsage.setLayoutData(new GridData(150, SWT.DEFAULT));
        contextBar = new ProgressBar(usage, SWT.HORIZONTAL);
        GridData barWidth = new GridData(SWT.FILL, SWT.CENTER, true, false);
        barWidth.widthHint = 44;
        contextBar.setLayoutData(barWidth);
        compact = button(usage, "Сжать контекст", this::compactContext);
        compact.setToolTipText("Создать сводку переписки выбранной моделью");

        Composite context = row(parent, 4);
        selectSource = button(context, "Подключение", this::chooseConnection);
        addObject = button(context, "Каталог", this::browseCatalog);
        viewContext = button(context, "Контекст", this::showContext);
        attachCode = new Button(context, SWT.CHECK);
        attachCode.setText("Выделенный SQL");
        attachCode.setToolTipText("Приложить выделение активного SQL-редактора. Код будет замаскирован.");
        attachCode.addListener(SWT.Selection, event -> refreshControls());
    }

    private void createHistoryTab() {
        history = new ChatHistoryPanel(tab("История"), this::openHistory);
        history.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
    }

    private Composite tab(String name) {
        TabItem item = new TabItem(tabs, SWT.NONE);
        item.setText(name);
        Composite panel = new Composite(tabs, SWT.NONE);
        panel.setLayout(layout(1, 10));
        item.setControl(panel);
        return panel;
    }

    private static GridLayout layout(int columns, int margin) {
        GridLayout layout = new GridLayout(columns, false);
        layout.marginWidth = margin;
        layout.marginHeight = margin;
        layout.horizontalSpacing = 8;
        layout.verticalSpacing = 8;
        return layout;
    }

    private static Composite row(Composite parent, int columns) {
        Composite row = new Composite(parent, SWT.NONE);
        row.setLayout(layout(columns, 0));
        row.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        return row;
    }

    private static Button button(Composite parent, String label, Runnable action) {
        Button button = new Button(parent, SWT.PUSH);
        button.setText(label);
        button.addListener(SWT.Selection, event -> action.run());
        return button;
    }

    private void newDialog() {
        active = draftFor(AiService.getInstance().agents().find(active.agentId()), active.modelProfileId());
        input.setText("");
        showChat();
    }

    private ChatHistory.Dialog draftFor(AgentCatalog.Agent agent, String profileId) {
        var dialog = new ChatHistory.Dialog("", agent.id(), AiService.getInstance().redactor().name(agent.name()));
        dialog.setModelProfileId(profileId);
        return dialog;
    }

    private void changeAgent() {
        int index = agentSelector.getSelectionIndex();
        if (index >= 0 && !availableAgents.get(index).id().equals(active.agentId())) {
            var agent = availableAgents.get(index);
            active.setAgent(agent.id(), AiService.getInstance().redactor().name(agent.name()));
            saveDialog(active);
            refreshHistory();
            refreshControls();
        }
    }

    private void refreshSelectors() {
        AiService service = AiService.getInstance();
        selectorService = service;
        availableAgents = service.agents().available();
        agentSelector.setItems(availableAgents.stream().map(AgentCatalog.Agent::name).toArray(String[]::new));
        int selected = 0;
        for (int i = 0; i < availableAgents.size(); i++) {
            if (availableAgents.get(i).id().equals(active.agentId())) {
                selected = i;
                break;
            }
        }
        agentSelector.select(selected);
        availableModels = service.models();
        String defaultModel = service.getPolicy().getModel();
        var names = new ArrayList<String>();
        names.add(defaultModel == null || defaultModel.isBlank() ? "Основная модель" : defaultModel);
        availableModels.forEach(model -> names.add(model.name()));
        modelSelector.setItems(names.toArray(String[]::new));
        modelSelector.select(0);
        for (int i = 0; i < availableModels.size(); i++) {
            if (availableModels.get(i).id().equals(active.modelProfileId())) {
                modelSelector.select(i + 1);
                break;
            }
        }
    }

    private void openHistory(ChatHistory.Dialog dialog) {
        if (active != dialog) {
            active = dialog;
            input.setText("");
        }
        showChat();
    }

    private void showChat() {
        tabs.setSelection(0);
        refreshSelectors();
        render();
        refreshControls();
        setFocus();
    }

    private void refreshHistory() {
        if (history != null && !history.isDisposed() && tabs.getSelectionIndex() == 1) {
            history.showDialogs(dialogs, active, pending::containsKey);
        }
    }

    private void render() {
        title.setText(active.title().replace("&", "&&"));
        transcript.clear();
        for (ChatMessage message : active.messages()) {
            appendMessage(message);
        }
        transcript.finishUpdate();
    }

    private void appendMessage(ChatMessage message) {
        boolean user = ChatMessage.USER.equals(message.getRole());
        String name = message.getAgentName();
        String author = name.isBlank() || AgentCatalog.DEFAULT_AGENT.name().equals(name)
            ? "Ассистент" : "Ассистент · " + name;
        transcript.add(user ? "Вы" : author, message.getContent(), user);
    }

    private boolean useCatalog(AiService service) {
        return service.isSendSchema() && !"Без метаданных".equals(approval.getText());
    }

    private MetadataContext activeCatalog() {
        if (pinnedContext != null && pinnedContext.canReadCatalog()) {
            return pinnedContext;
        }
        IEditorPart part = getSite().getPage().getActiveEditor();
        return new MetadataContext(part instanceof SQLEditor editor ? editor.getExecutionContext() : null, null);
    }

    private MetadataContext editorCatalog() {
        IEditorPart part = getSite().getPage().getActiveEditor();
        return new MetadataContext(part instanceof DBPContextProvider provider ? provider.getExecutionContext() : null,
            null);
    }

    private void chooseConnection() {
        chooseConnection(CatalogPicker.connectedSources());
    }

    private MetadataContext chooseConnection(List<MetadataContext> candidates) {
        if (candidates.isEmpty()) {
            setStatus("Подключите нужную базу в навигаторе DBeaver и повторите запрос.");
            return null;
        }
        MetadataContext chosen = CatalogPicker.chooseSource(getSite().getShell(), candidates);
        if (chosen != null) {
            pinnedContext = chosen;
            refreshControls();
        }
        return chosen;
    }

    private MetadataContext catalogForRequest(boolean required) {
        MetadataContext active = activeCatalog();
        if (active.canReadCatalog()) {
            return active;
        }
        List<MetadataContext> candidates = CatalogPicker.connectedSources();
        if (candidates.size() == 1) {
            return candidates.get(0);
        }
        return required ? chooseConnection(candidates) : active;
    }

    private void browseCatalog() {
        AiService service = AiService.getInstance();
        MetadataContext context = catalogForRequest(true);
        if (context != null) {
            CatalogPicker.browse(getSite().getShell(), context, service.redactor(),
                service.getPolicy().isEnabled() ? service.getPolicy().getMaxContextChars() : 12_000,
                request -> {
                    pinnedContext = context;
                    insertTag(request);
                });
        }
    }

    private void insertTag(MetadataRequest request) {
        String draft = input.getText().stripTrailing();
        input.setText(draft.isEmpty() ? request.tag() + " " : draft + " " + request.tag() + " ");
        input.setSelection(input.getCharCount());
        setFocus();
    }

    private void send() {
        if (pending.containsKey(active)) {
            return;
        }
        String draft = input.getText().strip();
        if (draft.isEmpty()) {
            return;
        }
        AiService service = AiService.getInstance();
        EditorContext editor = editor();
        String code = attachCode.getSelection() && editor.isSelectionOnly()
            ? editor.maskedSql(service.redactor()) : null;
        List<MetadataRequest> mentions = MetadataRequest.mentions(draft);
        boolean useMetadata = useCatalog(service);
        if (!useMetadata && !mentions.isEmpty()) {
            setStatus(service.isSendSchema() ? "Для этого объекта включите ручное или автоподтверждение."
                : "Доступ к каталогу отключён в настройках AI Assistant.");
            return;
        }
        MetadataContext context = useMetadata ? catalogForRequest(!mentions.isEmpty()) : MetadataContext.from(editor);
        if (context == null) {
            return;
        }
        if (useMetadata && context.canReadCatalog() && (!mentions.isEmpty() || !activeCatalog().canReadCatalog())) {
            pinnedContext = context;
        }
        String question = service.redactor().message(draft, context.postgresSql(), context.mysqlSql()).strip();
        if (question.isBlank()) {
            if (code == null || code.isBlank()) {
                setStatus("Введите вопрос или приложите SQL. Комментарии удаляются перед отправкой.");
                return;
            }
            question = "Проанализируй приложенный SQL.";
        }
        if (!mentions.isEmpty() && mentions.get(0).tag().equalsIgnoreCase(draft)) {
            question = (mentions.get(0).kind() == MetadataRequest.Kind.CATALOG
                ? "Перечисли доступные объекты схемы " : "Покажи структуру и объясни назначение объекта ") + question;
        }
        submit(service, question, code, mentions, context, null, draft);
    }

    private void submit(AiService service, String question, String code,
                        List<MetadataRequest> mentions, MetadataContext context,
                        Consumer<String> onAnswer, String draft) {
        if (pending.containsKey(active) || !service.getPolicy().isEnabled()) {
            setStatus(pending.containsKey(active) ? "Дождитесь текущего запроса." : service.getPolicy().getProblem());
            return;
        }
        boolean useMetadata = useCatalog(service);
        boolean auto = "Автоподтверждение".equals(approval.getText())
            && service.getResolution().allowsAutoApproval();
        AgentCatalog.Agent agent = service.agents().find(active.agentId());
        String scope = scopeFor(service, context);
        if (active.messageCount() > 0 && !active.scope().equals(scope)) {
            active = draftFor(agent, active.modelProfileId());
            render();
        }
        ChatHistory.Dialog target = active.messageCount() == 0
            ? new ChatHistory.Dialog(scope, agent.id(), service.redactor().name(agent.name())) : active;
        target.setModelProfileId(active.modelProfileId());
        active = target;
        SqlRedactor redactor = service.redactor();
        String previousMetadata = target.metadata();
        List<ChatMessage> recent = target.contextMessages(service.getSettings().getChatMaxTurns());
        String summary = target.summary();
        String profile = target.modelProfileId();
        String author = service.redactor().name(agent.name());
        Display display = getSite().getShell().getDisplay();
        String agentInstructions = service.agents().instructions(agent);
        Job task = new Job("SQL Assistant · " + target.agentName()) {
            @Override
            protected IStatus run(IProgressMonitor monitor) {
                ChatWorkflow.Interaction interaction = new ChatWorkflow.Interaction() {
                    @Override
                    public boolean approve(List<MetadataRequest> requests) {
                        return ask(display, monitor, () -> MessageDialog.openQuestion(getSite().getShell(),
                            "Подтвердите запрос метаданных",
                            target.agentName() + " · " + context.connectionName() + "\n\n"
                            + String.join("\n", requests.stream().map(MetadataRequest::label).toList())
                            + "\n\nРазрешить загрузку указанных метаданных?"));
                    }

                    @Override
                    public boolean preview(String payload) {
                        return ask(display, monitor, () -> new ContextPreviewDialog(getSite().getShell(),
                            service.getPolicy().getEndpoint(), payload).open() == Window.OK);
                    }

                    @Override
                    public void started() {
                        post(display, () -> {
                            record(target, ChatMessage.user(question));
                            if (target == active && draft != null && input.getText().strip().equals(draft)) {
                                input.setText("");
                            }
                        });
                    }

                    @Override
                    public void status(String message) {
                        post(display, () -> updateActivity(target, message));
                    }

                    @Override
                    public void context(String value) {
                        post(display, () -> {
                            target.setMetadata(value);
                            if (target == active) {
                                refreshControls();
                            }
                        });
                    }
                };
                try {
                    String answer = new ChatWorkflow(service.clientFor(profile), service.getResolution(), context,
                        useMetadata, auto, interaction, new DefaultProgressMonitor(monitor), service.contextTokens(profile))
                        .run(question, code, mentions, recent, previousMetadata, agentInstructions, summary);
                    post(display, () -> {
                        if (answer != null && !monitor.isCanceled()) {
                            record(target, new ChatMessage(ChatMessage.ASSISTANT,
                                redactor.message(answer, context.postgresSql(), context.mysqlSql()), author));
                        }
                        finish(target, answer == null ? "Запрос отменён." : null);
                        if (answer != null && !monitor.isCanceled() && onAnswer != null) {
                            onAnswer.accept(answer);
                        }
                    });
                } catch (Exception e) {
                    post(display, () -> finish(target, monitor.isCanceled() ? "Запрос отменён."
                        : "Ошибка · " + redactor.text(e.getMessage())));
                }
                return Status.OK_STATUS;
            }
        };
        if (!dialogs.contains(target)) {
            dialogs.add(target);
        }
        schedule(target, task, "Подготовка запроса…");
    }

    private String scopeFor(AiService service, MetadataContext context) {
        return AuditLog.sha256(service.getPolicy().getEndpoint() + "\n" + context.connectionId() + "\n"
            + useCatalog(service) + "\n" + service.getResolution().sensitiveTerms());
    }

    private static List<ChatMessage> redactMessages(List<ChatMessage> messages, SqlRedactor redactor,
                                                    boolean postgres, boolean mysql) {
        return messages.stream().map(message -> new ChatMessage(message.getRole(),
            redactor.message(message.getContent(), postgres, mysql)))
            .filter(message -> !message.getContent().isBlank()).toList();
    }

    private void compactContext() {
        ChatHistory.Dialog target = active;
        AiService service = AiService.getInstance();
        if (pending.containsKey(target) || !target.canCompact() || !service.getPolicy().isEnabled()) {
            return;
        }
        MetadataContext context = useCatalog(service) ? catalogForRequest(false) : editorCatalog();
        if (!target.scope().equals(scopeFor(service, context))) {
            setStatus("Для сжатия вернитесь к подключению и настройкам метаданных этого диалога.");
            return;
        }
        String profile = target.modelProfileId();
        SqlRedactor redactor = service.redactor();
        List<ChatMessage> source = target.unsummarizedMessages();
        String summary = target.summary();
        boolean postgres = context.postgresSql();
        boolean mysql = context.mysqlSql();
        int count = target.messageCount();
        Display display = getSite().getShell().getDisplay();
        Job task = new Job("SQL Assistant · Сжатие контекста") {
            @Override
            protected IStatus run(IProgressMonitor monitor) {
                try {
                    String result = ChatContext.compact(service.clientFor(profile), service.contextTokens(profile),
                        redactor.name(context.connectionName()), redactor.message(summary, postgres, mysql),
                        redactMessages(source, redactor, postgres, mysql), redactor, monitor::isCanceled);
                    long before = ChatContext.tokens(source)
                        + (summary.isBlank() ? 0 : ChatContext.tokens(ChatContext.summaryMessage(summary)));
                    post(display, () -> {
                        if (monitor.isCanceled()) {
                            finish(target, "Сжатие отменено.");
                        } else if (result == null || result.isBlank()
                                || ChatContext.tokens(ChatContext.summaryMessage(result)) >= before) {
                            finish(target, "Модель не сократила переписку. Контекст сохранён.");
                        } else {
                            target.setSummary(result, count);
                            saveDialog(target);
                            finish(target, storageProblem.isBlank() ? "Контекст сжат." : storageProblem);
                        }
                    });
                } catch (Exception e) {
                    post(display, () -> finish(target, monitor.isCanceled() ? "Сжатие отменено."
                        : "Ошибка сжатия · " + redactor.text(e.getMessage())));
                }
                return Status.OK_STATUS;
            }
        };
        schedule(target, task, "Модель сжимает переписку…");
    }

    private void schedule(ChatHistory.Dialog target, Job task, String message) {
        Display display = getSite().getShell().getDisplay();
        task.addJobChangeListener(new JobChangeAdapter() {
            @Override
            public void done(IJobChangeEvent event) {
                post(display, () -> {
                    if (pending.get(target) == task) {
                        finish(target, "Запрос отменён.");
                    }
                });
            }
        });
        pending.put(target, task);
        refreshHistory();
        updateActivity(target, message);
        refreshControls();
        task.schedule();
    }

    private void record(ChatHistory.Dialog dialog, ChatMessage message) {
        if (!dialogs.contains(dialog)) {
            dialogs.add(dialog);
        }
        dialog.add(message);
        saveDialog(dialog);
        if (active == dialog) {
            title.setText(active.title().replace("&", "&&"));
            appendMessage(message);
            transcript.finishUpdate();
        }
        refreshHistory();
    }

    private void saveDialog(ChatHistory.Dialog dialog) {
        if (dialog.messageCount() == 0) {
            return;
        }
        try {
            repository.save(dialog);
            storageProblem = "";
        } catch (IOException e) {
            storageProblem = "Историю не удалось сохранить";
        }
    }

    private boolean ask(Display display, IProgressMonitor monitor, BooleanSupplier question) {
        AtomicBoolean result = new AtomicBoolean(false);
        synchronized (approvalLock) {
            if (!display.isDisposed() && !monitor.isCanceled()) {
                display.syncExec(() -> {
                    if (isOpen() && !monitor.isCanceled()) {
                        result.set(question.getAsBoolean());
                    }
                });
            }
        }
        return result.get();
    }

    private void post(Display display, Runnable action) {
        if (!display.isDisposed()) {
            display.asyncExec(() -> {
                if (isOpen()) {
                    action.run();
                }
            });
        }
    }

    private boolean isOpen() {
        return transcript != null && !transcript.isDisposed();
    }

    private void finish(ChatHistory.Dialog dialog, String message) {
        pending.remove(dialog);
        activity.remove(dialog);
        if (dialog.messages().isEmpty()) {
            dialogs.remove(dialog);
        }
        refreshHistory();
        refreshControls();
        if (active == dialog && message != null) {
            setStatus(message);
        }
    }

    private void updateActivity(ChatHistory.Dialog dialog, String message) {
        if (pending.containsKey(dialog)) {
            activity.put(dialog, message);
            if (dialog == active) {
                setStatus(message);
            }
        }
    }

    private void refreshControls() {
        if (send == null || send.isDisposed() || active == null) {
            return;
        }
        AiService service = AiService.getInstance();
        if (service != selectorService) {
            refreshSelectors();
        }
        boolean allowed = service.getPolicy().isEnabled();
        boolean hasMetadata = service.isSendSchema();
        boolean hasAuto = hasMetadata && service.getResolution().allowsAutoApproval();
        String[] modes = hasAuto ? new String[] {"Вручную", "Автоподтверждение", "Без метаданных"}
            : new String[] {"Вручную", "Без метаданных"};
        if (approval.getItemCount() != modes.length) {
            String selected = approval.getText();
            approval.setItems(modes);
            int index = approval.indexOf(selected);
            approval.select(index < 0 ? 0 : index);
        }
        boolean busy = pending.containsKey(active);
        agentSelector.setEnabled(!busy && !service.isSettingsLocked());
        modelSelector.setEnabled(!busy && !availableModels.isEmpty());
        compact.setEnabled(!busy && allowed && active.canCompact());
        approval.setEnabled(!busy && hasMetadata);
        settings.setEnabled(pending.isEmpty());
        addObject.setEnabled(!busy && useCatalog(service));
        selectSource.setEnabled(!busy && hasMetadata);
        send.setEnabled(!busy && allowed && !input.getText().isBlank());
        stop.setEnabled(busy);
        viewContext.setEnabled(!active.metadata().isBlank() || !active.summary().isBlank());
        MetadataContext context = activeCatalog();
        refreshContextUsage(service, useCatalog(service) ? context : editorCatalog());
        setStatus(busy ? activity.getOrDefault(active, "Подготовка запроса…") : ready(service, context));
    }

    private void refreshContextUsage(AiService service, MetadataContext context) {
        int window = service.contextTokens(active.modelProfileId());
        boolean useMetadata = useCatalog(service) && context.canReadCatalog();
        boolean sameScope = active.messageCount() > 0 && active.scope().equals(scopeFor(service, context));
        AgentCatalog catalog = service.agents();
        String instructions = catalog.instructions(catalog.find(active.agentId()));
        long used = ChatContext.tokens(ChatWorkflow.systemMessage(service.getPolicy().getSystemPrompt(),
            instructions, useMetadata)) + ChatContext.tokens(ChatMessage.user(input.getText()));
        String code = attachCode.getSelection() ? EditorContext.selectionText(getSite().getPage().getActiveEditor())
            : null;
        if (code != null) {
            int limit = service.getPolicy().getMaxContextChars() / (useMetadata ? 2 : 1);
            used += ChatContext.estimate(code.substring(0, Math.min(code.length(), limit))) + 10;
        } else if (sameScope && useMetadata && !active.metadata().isBlank()) {
            used += ChatContext.estimate(active.metadata()) + 14;
        }
        if (sameScope) {
            used += ChatContext.tokens(active.contextMessages(service.getSettings().getChatMaxTurns()));
            if (!active.summary().isBlank()) {
                used += ChatContext.tokens(ChatContext.summaryMessage(active.summary()));
            }
        }
        contextUsage.setText(String.format(Locale.ROOT, "≈ %.1f / %.1f тыс.", used / 1_000.0, window / 1_000.0));
        String tooltip = "Оценка токенов перед отбором истории. Резерв ответа: "
            + ChatContext.answerTokens(window) + " токенов.";
        contextUsage.setToolTipText(tooltip);
        contextBar.setToolTipText(tooltip);
        contextBar.setMaximum(window);
        contextBar.setSelection((int) Math.min(used, window));
    }

    private String ready(AiService service, MetadataContext context) {
        var policy = service.getPolicy();
        if (!policy.isEnabled()) {
            return "Настройте подключение к модели";
        }
        String source = !useCatalog(service) ? "Метаданные отключены"
            : context.canReadCatalog() ? service.redactor().name(context.connectionName())
            : "Выберите подключение для каталога";
        ModelProfile model = service.model(active.modelProfileId());
        return (model == null ? policy.getModel() : model.model()) + " · " + source + " · Маскирование включено";
    }

    private void setStatus(String message) {
        status.setText((message + (storageProblem.isBlank() ? "" : "  ·  " + storageProblem))
            .replace("&", "&&"));
        status.requestLayout();
    }

    private void showContext() {
        String summary = active.summary().isBlank() ? "" : "### Сводка переписки\n" + active.summary();
        String metadata = active.metadata().isBlank() ? "" : "### Метаданные\n" + active.metadata();
        ContextPreviewDialog.inspect(getSite().getShell(), "Контекст диалога",
            (summary + "\n\n" + metadata).strip()).open();
    }

    private void showMaskedSql() {
        EditorContext editor = editor();
        String source = editor.maskedSql(AiService.getInstance().redactor());
        if (source == null || source.isBlank()) {
            setStatus("Откройте SQL-редактор, чтобы проверить маскирование.");
            return;
        }
        ContextPreviewDialog.inspect(getSite().getShell(), "Маскирование SQL", source).open();
    }

    private EditorContext editor() {
        IEditorPart part = getSite().getPage().getActiveEditor();
        return EditorContext.from(part instanceof SQLEditor ? part : null);
    }

    private void openPreferences() {
        AiPreferencePage.openFromChat(getSite().getShell());
        AiService.reload();
        refreshControls();
    }

    private void checkUpdates() {
        String feed = AiService.getInstance().getSettings().getUpdateFeed();
        Display display = getSite().getShell().getDisplay();
        new Job("SQL Assistant · Проверка обновлений") {
            @Override
            protected IStatus run(IProgressMonitor monitor) {
                UpdateChecker.Result result = UpdateChecker.check(AiVersion.current(), feed);
                post(display, () -> MessageDialog.openInformation(getSite().getShell(),
                    "Обновления SQL Assistant", result.getMessage()));
                return Status.OK_STATUS;
            }
        }.schedule();
    }

    @Override
    public void setFocus() {
        if (input != null && !input.isDisposed() && tabs.getSelectionIndex() == 0) {
            refreshControls();
            input.setFocus();
        } else if (history != null && !history.isDisposed() && tabs.getSelectionIndex() == 1) {
            history.focusSearch();
        }
    }

    @Override
    public void dispose() {
        for (Job task : pending.values()) {
            task.cancel();
        }
        super.dispose();
    }

    public static void attachObject(DBNDatabaseNode node) {
        DBSObject object = node.getObject();
        if (object != null) {
            AiChatView view = showView();
            MetadataRequest request = MetadataContext.reference(object);
            if (view == null) {
                return;
            }
            if (request == null || !AiService.getInstance().isSendSchema()) {
                view.setStatus("Поддерживаются именованные таблицы, процедуры и функции.");
                return;
            }
            view.showChat();
            view.pinnedContext = new MetadataContext(node.getExecutionContext(), object);
            view.insertTag(request);
        }
    }

    public static void runEditorTask(String question, String maskedCode, EditorContext editor,
                                     Consumer<String> onAnswer) {
        AiChatView view = showView();
        if (view != null) {
            view.tabs.setSelection(0);
            AiService service = AiService.getInstance();
            view.submit(service, question, maskedCode, List.of(), MetadataContext.from(editor),
                onAnswer, null);
        }
    }

    private static AiChatView showView() {
        var window = PlatformUI.getWorkbench().getActiveWorkbenchWindow();
        IWorkbenchPage page = window == null ? null : window.getActivePage();
        if (page == null) {
            return null;
        }
        try {
            return (AiChatView) page.showView(ID);
        } catch (PartInitException e) {
            MessageDialog.openError(window.getShell(), "SQL Assistant", e.getMessage());
            return null;
        }
    }
}
