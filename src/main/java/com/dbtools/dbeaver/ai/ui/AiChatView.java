package com.dbtools.dbeaver.ai.ui;

import java.io.IOException;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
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
import org.eclipse.swt.widgets.TabFolder;
import org.eclipse.swt.widgets.TabItem;
import org.eclipse.swt.widgets.Text;
import org.eclipse.ui.IEditorPart;
import org.eclipse.ui.IWorkbenchPage;
import org.eclipse.ui.PartInitException;
import org.eclipse.ui.PlatformUI;
import org.eclipse.ui.part.ViewPart;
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
import com.dbtools.dbeaver.ai.net.ChatHistory;
import com.dbtools.dbeaver.ai.net.ChatMessage;
import com.dbtools.dbeaver.ai.net.ChatWorkflow;
import com.dbtools.dbeaver.ai.prefs.AiSettings;
import com.dbtools.dbeaver.ai.prefs.AgentCatalog;
import com.dbtools.dbeaver.ai.sql.SqlRedactor;
import com.dbtools.dbeaver.ai.update.UpdateChecker;

/** Чат, локальная история и подтверждения запросов структуры. */
public final class AiChatView extends ViewPart {
    public static final String ID = "com.dbtools.dbeaver.ai.view.chat";
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")
        .withZone(ZoneId.systemDefault());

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
    private org.eclipse.swt.widgets.List history;
    private Text filter;
    private List<ChatHistory.Dialog> visibleDialogs = List.of();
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
    private List<AgentCatalog.Agent> availableAgents = List.of();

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

        tabs = new TabFolder(parent, SWT.NONE);
        tabs.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        createChatTab();
        createHistoryTab();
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
        active = dialogs.isEmpty() ? new ChatHistory.Dialog("") : dialogs.get(0);
        refreshAgents();
        refreshHistory();
        render();
        refreshControls();
    }

    private void createChatTab() {
        Composite panel = tab("Диалог");
        Composite conversation = row(panel, 2);
        title = new Label(conversation, SWT.NONE);
        title.setFont(JFaceResources.getBannerFont());
        title.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        agentSelector = new Combo(conversation, SWT.READ_ONLY | SWT.DROP_DOWN);
        GridData agentWidth = new GridData(SWT.END, SWT.CENTER, false, false);
        agentWidth.widthHint = 156;
        agentSelector.setLayoutData(agentWidth);
        agentSelector.setToolTipText("Агент текущего диалога. Выбор другого агента открывает новый диалог.");
        agentSelector.addListener(SWT.Selection, event -> changeAgent());
        transcript = new ChatTranscript(panel);
        transcript.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));

        Composite context = row(panel, 4);
        selectSource = button(context, "Подключение", this::chooseConnection);
        addObject = button(context, "Каталог", this::browseCatalog);
        viewContext = button(context, "Контекст", this::showContext);
        attachCode = new Button(context, SWT.CHECK);
        attachCode.setText("Выделенный SQL");
        attachCode.setToolTipText("Приложить выделение активного SQL-редактора. Код будет замаскирован.");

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

    private void createHistoryTab() {
        Composite panel = tab("История");
        filter = new Text(panel, SWT.SEARCH | SWT.ICON_SEARCH | SWT.ICON_CANCEL | SWT.BORDER);
        filter.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        filter.setMessage("Найти диалог");
        filter.addModifyListener(event -> refreshHistory());
        history = new org.eclipse.swt.widgets.List(panel, SWT.BORDER | SWT.V_SCROLL | SWT.H_SCROLL);
        history.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
        history.addListener(SWT.DefaultSelection, event -> openHistory());
        button(panel, "Открыть диалог", this::openHistory);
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
        active = draftFor(AiService.getInstance().agents().find(active.agentId()));
        input.setText("");
        showChat();
    }

    private ChatHistory.Dialog draftFor(AgentCatalog.Agent agent) {
        return new ChatHistory.Dialog("", agent.id(), AiService.getInstance().redactor().name(agent.name()));
    }

    private void changeAgent() {
        int index = agentSelector.getSelectionIndex();
        if (index >= 0 && !availableAgents.get(index).id().equals(active.agentId())) {
            active = draftFor(availableAgents.get(index));
            showChat();
        }
    }

    private void refreshAgents() {
        availableAgents = AiService.getInstance().agents().available();
        agentSelector.setItems(availableAgents.stream().map(AgentCatalog.Agent::name).toArray(String[]::new));
        int selected = 0;
        for (int i = 0; i < availableAgents.size(); i++) {
            if (availableAgents.get(i).id().equals(active.agentId())) {
                selected = i;
                break;
            }
        }
        agentSelector.select(selected);
    }

    private void openHistory() {
        int index = history.getSelectionIndex();
        if (index >= 0 && index < visibleDialogs.size()) {
            active = visibleDialogs.get(index);
            input.setText("");
            showChat();
        }
    }

    private void showChat() {
        tabs.setSelection(0);
        refreshAgents();
        render();
        refreshControls();
        setFocus();
    }

    private void refreshHistory() {
        if (history == null || history.isDisposed()) {
            return;
        }
        String query = filter.getText().strip().toLowerCase(java.util.Locale.ROOT);
        int selected = history.getSelectionIndex();
        ChatHistory.Dialog selection = selected >= 0 && selected < visibleDialogs.size()
            ? visibleDialogs.get(selected) : null;
        visibleDialogs = dialogs.stream()
            .filter(dialog -> (dialog.title() + " " + dialog.agentName())
                .toLowerCase(java.util.Locale.ROOT).contains(query))
            .sorted(Comparator.comparing(ChatHistory.Dialog::updated).reversed()).toList();
        history.setItems(visibleDialogs.stream()
            .map(dialog -> dialog.title() + "   ·   " + dialog.agentName()
                + "   ·   " + (pending.containsKey(dialog) ? "В работе" : DATE.format(dialog.updated())))
            .toArray(String[]::new));
        int nextIndex = selection == null ? -1 : visibleDialogs.indexOf(selection);
        if (nextIndex >= 0) {
            history.select(nextIndex);
        }
    }

    private void render() {
        title.setText(active.title().replace("&", "&&"));
        transcript.clear();
        for (ChatMessage message : active.messages()) {
            appendMessage(active, message);
        }
        transcript.finishUpdate();
    }

    private void appendMessage(ChatHistory.Dialog dialog, ChatMessage message) {
        boolean user = ChatMessage.USER.equals(message.getRole());
        String author = AgentCatalog.DEFAULT_ID.equals(dialog.agentId()) ? "Ассистент"
            : "Ассистент · " + dialog.agentName();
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
        if (!mentions.isEmpty()) {
            pinnedContext = context;
        }
        String question = service.redactor().message(draft);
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
        String scope = AuditLog.sha256(service.getPolicy().getEndpoint() + "\n"
            + context.connectionId() + "\n" + useMetadata + "\n" + service.getResolution().sensitiveTerms());
        if (!active.agentId().equals(agent.id()) || (!active.messages().isEmpty() && !active.scope().equals(scope))) {
            active = draftFor(agent);
            render();
        }
        ChatHistory.Dialog target = active.messages().isEmpty()
            ? new ChatHistory.Dialog(scope, agent.id(), service.redactor().name(agent.name())) : active;
        active = target;
        SqlRedactor redactor = service.redactor();
        String previousMetadata = target.metadata();
        List<ChatMessage> recent = target.recent(Math.max(2, service.getSettings().getChatMaxTurns()))
            .stream().map(message -> new ChatMessage(message.getRole(),
                redactor.message(message.getContent()))).toList();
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
                    String answer = new ChatWorkflow(service.getClient(), service.getResolution(), context,
                        useMetadata, auto, interaction, new DefaultProgressMonitor(monitor))
                        .run(question, code, mentions, recent,
                            previousMetadata, agentInstructions);
                    post(display, () -> {
                        if (answer != null && !monitor.isCanceled()) {
                            record(target, ChatMessage.assistant(redactor.message(answer)));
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
        if (!dialogs.contains(target)) {
            dialogs.add(target);
        }
        refreshHistory();
        updateActivity(target, "Подготовка запроса…");
        refreshControls();
        task.schedule();
    }

    private void record(ChatHistory.Dialog dialog, ChatMessage message) {
        if (!dialogs.contains(dialog)) {
            dialogs.add(dialog);
        }
        dialog.add(message);
        try {
            repository.save(dialog);
            storageProblem = "";
        } catch (IOException e) {
            storageProblem = "Историю не удалось сохранить";
        }
        if (active == dialog) {
            title.setText(active.title().replace("&", "&&"));
            appendMessage(dialog, message);
            transcript.finishUpdate();
        }
        refreshHistory();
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
        if (send == null || send.isDisposed()) {
            return;
        }
        AiService service = AiService.getInstance();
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
        approval.setEnabled(!busy && hasMetadata);
        settings.setEnabled(pending.isEmpty());
        addObject.setEnabled(!busy && useCatalog(service));
        selectSource.setEnabled(!busy && hasMetadata);
        send.setEnabled(!busy && allowed && !input.getText().isBlank());
        stop.setEnabled(busy);
        viewContext.setEnabled(active != null && !active.metadata().isBlank());
        setStatus(busy ? activity.getOrDefault(active, "Подготовка запроса…") : ready());
    }

    private String ready() {
        AiService service = AiService.getInstance();
        var policy = service.getPolicy();
        if (!policy.isEnabled()) {
            return "Настройте подключение к модели";
        }
        MetadataContext context = activeCatalog();
        String source = !useCatalog(service) ? "Метаданные отключены"
            : context.canReadCatalog() ? service.redactor().name(context.connectionName())
            : "Выберите подключение для каталога";
        return policy.getModel() + " · " + source + " · Маскирование включено";
    }

    private void setStatus(String message) {
        status.setText((message + (storageProblem.isBlank() ? "" : "  ·  " + storageProblem))
            .replace("&", "&&"));
        status.requestLayout();
    }

    private void showContext() {
        ContextPreviewDialog.inspect(getSite().getShell(), "Контекст базы", active.metadata()).open();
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
        refreshAgents();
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
            input.setFocus();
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
