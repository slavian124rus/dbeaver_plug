package com.dbtools.dbeaver.ai.ui;

import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.jface.dialogs.Dialog;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.jface.dialogs.ProgressMonitorDialog;
import org.eclipse.jface.preference.PreferencePage;
import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Spinner;
import org.eclipse.swt.widgets.Text;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.ui.IWorkbench;
import org.eclipse.ui.IWorkbenchPreferencePage;
import com.dbtools.dbeaver.ai.AiService;
import com.dbtools.dbeaver.ai.SecretStore;
import com.dbtools.dbeaver.ai.prefs.AiSettings;

/**
 * Window -> Preferences -> AI Assistant.
 * Пользователь сам задаёт адрес API и модель; администратор может запретить это
 * файлом политики (ai.lock.settings=true) — тогда поля только для чтения.
 */
public class AiPreferencePage extends PreferencePage implements IWorkbenchPreferencePage {

    private Text endpointField;
    private Text modelField;
    private Spinner timeoutSpinner;
    private Spinner turnsSpinner;
    private Text sensitiveTermsField;
    private Button sendSchema;
    private Button insecureLoopback;
    private Text systemPromptField;
    private Text updateFeedField;
    private Text apiKeyField;
    private ProfileSettings profiles;
    private Text privacySample;
    private Label sourceLabel;
    private Label keyStateLabel;

    @Override
    public void init(IWorkbench workbench) {
        setPreferenceStore(null);
    }

    static void openFromChat(Shell parent) {
        AiPreferencePage page = new AiPreferencePage();
        page.noDefaultAndApplyButton();
        new Dialog(parent) {
            @Override
            protected boolean isResizable() {
                return true;
            }

            @Override
            protected void configureShell(Shell shell) {
                super.configureShell(shell);
                shell.setText("Настройки SQL Assistant");
            }

            @Override
            protected Control createDialogArea(Composite parent) {
                Composite area = (Composite) super.createDialogArea(parent);
                page.createControl(area);
                page.getControl().setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
                return area;
            }

            @Override
            protected void createButtonsForButtonBar(Composite parent) {
                createButton(parent, IDialogConstants.OK_ID, "Сохранить", true);
                createButton(parent, IDialogConstants.CANCEL_ID, "Отмена", false);
            }

            @Override
            protected void okPressed() {
                if (page.performOk()) {
                    super.okPressed();
                }
            }
        }.open();
        page.dispose();
    }

    @Override
    protected Control createContents(Composite parent) {
        AiService service = AiService.getInstance();
        profiles = new ProfileSettings(parent.getShell(), service.getSettings().getAgents(), service.isSettingsLocked());
        Composite root = new Composite(parent, SWT.NONE);
        GridLayout columns = new GridLayout(2, false);
        columns.marginWidth = 0;
        columns.horizontalSpacing = 16;
        root.setLayout(columns);

        var navigation = new org.eclipse.swt.widgets.List(root, SWT.SINGLE | SWT.BORDER);
        navigation.setItems("Подключение", "Агенты", "Навыки", "Метаданные", "Маскирование", "Обновления");
        GridData rail = new GridData(SWT.FILL, SWT.FILL, false, true);
        rail.widthHint = 148;
        rail.heightHint = 440;
        navigation.setLayoutData(rail);

        var viewport = new org.eclipse.swt.custom.ScrolledComposite(root, SWT.V_SCROLL);
        GridData viewportData = new GridData(SWT.FILL, SWT.FILL, true, true);
        viewportData.widthHint = 610;
        viewportData.heightHint = 490;
        viewport.setLayoutData(viewportData);
        viewport.setExpandHorizontal(true);
        viewport.setExpandVertical(true);
        Composite stack = new Composite(viewport, SWT.NONE);
        var layout = new org.eclipse.swt.custom.StackLayout();
        stack.setLayout(layout);
        viewport.setContent(stack);

        Composite connection = section(stack, "Подключение к модели");
        createConnection(connection);
        Composite agents = section(stack, "Агенты");
        description(agents, "У каждого агента своя задача и набор навыков. Выберите агента в чате или начните с ним новый диалог.");
        profiles.createAgentPage(agents);
        Composite skills = section(stack, "Навыки");
        description(skills, "Навык — текст инструкции для модели. Создайте его здесь или импортируйте Markdown. "
            + "Содержимое отправляется модели после маскирования вместе с инструкцией агента. "
            + "Команды и ссылки из навыка остаются текстом.");
        profiles.createSkillPage(skills);
        Composite metadata = section(stack, "Метаданные и история");
        createMetadata(metadata);
        Composite privacy = section(stack, "Маскирование информации");
        createPrivacy(privacy);
        Composite updates = section(stack, "Обновления");
        createUpdates(updates);

        Control[] pages = {connection, agents, skills, metadata, privacy, updates};
        Runnable resize = () -> {
            if (layout.topControl != null) {
                viewport.setMinHeight(layout.topControl.computeSize(
                    Math.max(100, viewport.getClientArea().width), SWT.DEFAULT, true).y);
            }
        };
        navigation.addListener(SWT.Selection, event -> {
            int index = navigation.getSelectionIndex();
            if (index >= 0) {
                layout.topControl = pages[index];
                stack.layout(true, true);
                viewport.setOrigin(0, 0);
                resize.run();
            }
        });
        viewport.addListener(SWT.Resize, event -> resize.run());
        if (service.isSettingsLocked()) {
            description(agents, "Профили и навыки отключены политикой администратора.");
        }
        navigation.select(0);
        layout.topControl = connection;
        loadValues();
        return root;
    }

    private static Composite section(Composite stack, String title) {
        Composite page = new Composite(stack, SWT.NONE);
        GridLayout layout = new GridLayout(2, false);
        layout.marginWidth = 8;
        layout.marginHeight = 6;
        layout.verticalSpacing = 10;
        page.setLayout(layout);
        Label heading = new Label(page, SWT.NONE);
        heading.setFont(org.eclipse.jface.resource.JFaceResources.getHeaderFont());
        heading.setText(title);
        heading.setLayoutData(span(SWT.TOP));
        return page;
    }

    private static GridData span(int vertical) {
        GridData data = new GridData(SWT.FILL, vertical, true, false);
        data.horizontalSpan = 2;
        return data;
    }

    private static Label description(Composite page, String text) {
        Label label = new Label(page, SWT.WRAP);
        label.setText(text);
        GridData data = span(SWT.TOP);
        data.widthHint = 460;
        label.setLayoutData(data);
        return label;
    }

    private void createConnection(Composite page) {
        sourceLabel = description(page, "");
        endpointField = addText(page, "Базовый URL", 40);
        endpointField.setMessage("https://example.com/v1");
        modelField = addText(page, "Модель", 35);

        new Label(page, SWT.NONE).setText("Ключ API");
        Composite keyRow = new Composite(page, SWT.NONE);
        GridLayout keys = new GridLayout(2, false);
        keys.marginWidth = 0;
        keys.marginHeight = 0;
        keyRow.setLayout(keys);
        keyRow.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        apiKeyField = new Text(keyRow, SWT.BORDER | SWT.PASSWORD);
        apiKeyField.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
        Button showKey = button(keyRow, "Показать", SWT.CHECK, null);
        showKey.addListener(SWT.Selection, event ->
            apiKeyField.setEchoChar(showKey.getSelection() ? '\0' : '\u2022'));
        keyStateLabel = description(page, "");

        new Label(page, SWT.NONE).setText("Таймаут, мс");
        timeoutSpinner = new Spinner(page, SWT.BORDER);
        timeoutSpinner.setMinimum(1_000);
        timeoutSpinner.setMaximum(600_000);
        timeoutSpinner.setIncrement(5_000);
        insecureLoopback = addCheck(page, "Разрешить HTTP на локальном адресе");

        new Label(page, SWT.NONE).setText("Общие инструкции");
        systemPromptField = new Text(page, SWT.BORDER | SWT.MULTI | SWT.V_SCROLL | SWT.WRAP);
        GridData promptData = new GridData(SWT.FILL, SWT.TOP, true, false);
        promptData.heightHint = 78;
        systemPromptField.setLayoutData(promptData);

        Composite actions = new Composite(page, SWT.NONE);
        actions.setLayoutData(span(SWT.TOP));
        actions.setLayout(new GridLayout(3, false));
        button(actions, "Проверить подключение", SWT.PUSH, this::testConnection);
        button(actions, "Вставить ключ", SWT.PUSH, this::pasteFromClipboard);
        button(actions, "Удалить ключ", SWT.PUSH, this::clearApiKey);
    }

    private void createMetadata(Composite page) {
        sendSchema = addCheck(page, "Разрешить чтение структуры базы");
        description(page, "Доступны список объектов схемы, определения процедур и функций, колонки и ключи. "
            + "В чате есть ручное подтверждение, автоподтверждение и режим без метаданных. "
            + "Плагин не читает строки таблиц и не выполняет SQL.");
        new Label(page, SWT.NONE).setText("Сообщений в контексте");
        turnsSpinner = new Spinner(page, SWT.BORDER);
        turnsSpinner.setMinimum(2);
        turnsSpinner.setMaximum(60);
        description(page, "Локальная история хранит замаскированную переписку и последний контекст базы.");
    }

    private void createPrivacy(Composite page) {
        description(page, "Перед запросом плагин маскирует выделенный SQL, определения объектов, вопрос, "
            + "историю, инструкции агента и подключённые навыки. Для SQL сохраняется полезная структура запроса.");
        description(page, "В SQL скрываются непустые строковые литералы, комментарии и длинные числа. "
            + "В тексте и именах дополнительно ищутся URL, домены, адреса, токены, пароли и заданные префиксы.");
        description(page, "Известные префиксы knfmp и chop включены. Добавьте сюда внутренние названия, "
            + "которые нужно скрывать вне кавычек. Сопоставление работает без учёта регистра. "
            + "Маска выглядит как *****. Она остаётся видимой в чате, чтобы было понятно, где скрыто значение.");
        description(page, "Распознавание секретов опирается на известные форматы и заданные слова. "
            + "Для нестандартных значений добавьте свои правила. Ключ подключения используется для авторизации API.");
        description(page, "Названия объектов и колонок нужны для разбора структуры и передаются, если не попадают под правила. "
            + "Редактируемый текст агентов и навыков хранится в локальных настройках. Модель получает обработанный текст.");
        sensitiveTermsField = addText(page, "Слова и префиксы", 35);
        sensitiveTermsField.setMessage("Через запятую");
        description(page, "Предпросмотр: вставьте пример SQL и посмотрите, как он будет выглядеть после обработки. "
            + "Действующие правила администратора также применяются.");
        privacySample = new Text(page, SWT.BORDER | SWT.MULTI | SWT.WRAP | SWT.V_SCROLL);
        GridData sample = span(SWT.TOP);
        sample.heightHint = 68;
        privacySample.setLayoutData(sample);
        privacySample.setText("SELECT id FROM orders WHERE batch = 'chop_demo' AND batch_id = 123456;");
        button(page, "Проверить локально", SWT.PUSH, this::previewPrivacy).setLayoutData(span(SWT.TOP));
    }

    private void previewPrivacy() {
        String terms = AiService.resolve(stagedSettings()).sensitiveTerms();
        var redactor = new com.dbtools.dbeaver.ai.sql.SqlRedactor(terms);
        ContextPreviewDialog.inspect(getShell(), "Предпросмотр маскирования", redactor.sql(privacySample.getText())).open();
    }

    private void createUpdates(Composite page) {
        updateFeedField = addText(page, "Источник обновлений", 37);
        description(page, "Укажите сетевую папку или адрес latest.json. Проверка запускается из меню чата.");
        button(page, "Выбрать папку…", SWT.PUSH, this::pickUpdateFeed).setLayoutData(span(SWT.TOP));
    }

    private static Button button(Composite parent, String label, int style, Runnable action) {
        Button button = new Button(parent, style);
        button.setText(label);
        if (action != null) {
            button.addListener(SWT.Selection, event -> action.run());
        }
        return button;
    }

    private Text addText(Composite parent, String label, int width) {
        new Label(parent, SWT.NONE).setText(label);
        Text field = new Text(parent, SWT.BORDER);
        GridData data = new GridData(SWT.FILL, SWT.CENTER, true, false);
        data.widthHint = width * 8;
        field.setLayoutData(data);
        return field;
    }

    private Button addCheck(Composite parent, String label) {
        Button check = new Button(parent, SWT.CHECK);
        check.setText(label);
        GridData data = new GridData(SWT.FILL, SWT.CENTER, true, false);
        data.horizontalSpan = 2;
        check.setLayoutData(data);
        return check;
    }

    private void loadValues() {
        AiService service = AiService.getInstance();
        AiSettings settings = service.getSettings();
        boolean locked = service.isSettingsLocked();

        endpointField.setText(settings.getEndpoint());
        modelField.setText(settings.getModel());
        timeoutSpinner.setSelection(Math.max(1_000, settings.getTimeoutMs()));
        turnsSpinner.setSelection(Math.max(2, settings.getChatMaxTurns()));
        sensitiveTermsField.setText(locked ? service.getResolution().sensitiveTerms()
            : settings.getSensitiveTerms().replaceAll("[\\r\\n]+", ", "));
        sendSchema.setSelection(settings.isSendSchema());
        insecureLoopback.setSelection(settings.isAllowInsecureLoopback());
        systemPromptField.setText(settings.getSystemPrompt());
        updateFeedField.setText(settings.getUpdateFeed());
        // сам ключ не показываем: он в защищённом хранилище
        apiKeyField.setText("");

        endpointField.setEnabled(!locked);
        modelField.setEnabled(!locked);
        timeoutSpinner.setEnabled(!locked);
        turnsSpinner.setEnabled(!locked);
        sensitiveTermsField.setEnabled(!locked);
        sendSchema.setEnabled(!locked);
        insecureLoopback.setEnabled(!locked);
        systemPromptField.setEnabled(!locked);

        sourceLabel.setText("Источник настроек: " + service.getResolution().source()
            + (locked ? "\nПоля заблокированы администратором." : ""));
        keyStateLabel.setText(keyStatusText());
    }

    private String keyStatusText() {
        String key = SecretStore.getApiKey();
        if (key == null) {
            return "Ключ API не задан. Вставьте ключ в поле выше — он сохранится "
                + "в защищённом хранилище ОС (не в файле настроек).";
        }
        return "Ключ сохранён в защищённом хранилище ОС ("
            + SecretStore.maskedTail(key) + "). "
            + "Поле выше оставьте пустым, чтобы не менять.";
    }

    private void clearApiKey() {
        if (!MessageDialog.openQuestion(getShell(), "Удалить ключ API", "Удалить ключ из хранилища DBeaver?")) {
            return;
        }
        try {
            SecretStore.clearApiKey();
            apiKeyField.setText("");
            keyStateLabel.setText(keyStatusText());
        } catch (Exception e) {
            MessageDialog.openError(getShell(), "AI",
                "Не удалось удалить ключ: " + e.getMessage());
        }
    }

    private void pasteFromClipboard() {
        org.eclipse.swt.dnd.Clipboard clipboard =
            new org.eclipse.swt.dnd.Clipboard(getShell().getDisplay());
        try {
            Object data = clipboard.getContents(org.eclipse.swt.dnd.TextTransfer.getInstance());
            if (data instanceof String) {
                apiKeyField.setText(((String) data).trim());
            }
        } finally {
            clipboard.dispose();
        }
    }

    /** Выбор папки обновлений — чтобы путь не набирался вручную и не терял слэши. */
    private void pickUpdateFeed() {
        org.eclipse.swt.widgets.DirectoryDialog dialog =
            new org.eclipse.swt.widgets.DirectoryDialog(getShell());
        dialog.setText("Папка с latest.json");
        dialog.setMessage("Выберите папку обновлений (сетевой диск или локальная копия облака)");
        String current = updateFeedField.getText();
        if (current != null && !current.isBlank() && !current.contains("://")) {
            dialog.setFilterPath(current);
        }
        String selected = dialog.open();
        if (selected != null) {
            updateFeedField.setText(selected);
        }
    }

    private void testConnection() {
        AiService service = AiService.preview(stagedSettings(), apiKeyField.getText().strip());
        if (!service.getPolicy().isEnabled()) {
            MessageDialog.openWarning(getShell(), "AI",
                "Настройки неполные: " + service.getPolicy().getProblem());
            return;
        }
        try {
            new ProgressMonitorDialog(getShell()).run(true, false, monitor -> {
                monitor.beginTask("Проверка подключения к модели…", org.eclipse.core.runtime.IProgressMonitor.UNKNOWN);
                try {
                    service.getClient().complete("preferences", "", "Ответь одним словом: ok");
                } catch (com.dbtools.dbeaver.ai.net.AiException e) {
                    throw new java.lang.reflect.InvocationTargetException(e);
                } finally {
                    monitor.done();
                }
            });
            MessageDialog.openInformation(getShell(), "AI", "Подключение работает.");
        } catch (java.lang.reflect.InvocationTargetException e) {
            MessageDialog.openError(getShell(), "AI",
                "Не удалось подключиться. " + service.redactor().text(e.getCause().getMessage()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private AiSettings stagedSettings() {
        AiSettings settings = AiSettings.load();
        boolean locked = AiService.getInstance().isSettingsLocked();
        if (!locked) {
            settings.setEndpoint(endpointField.getText());
            settings.setModel(modelField.getText());
            settings.setTimeoutMs(timeoutSpinner.getSelection());
            settings.setChatMaxTurns(turnsSpinner.getSelection());
            settings.setSensitiveTerms(sensitiveTermsField.getText());
            settings.setSendSchema(sendSchema.getSelection());
            settings.setAllowInsecureLoopback(insecureLoopback.getSelection());
            settings.setSystemPrompt(systemPromptField.getText());
            settings.setAgents(profiles.values());
        }
        settings.setUpdateFeed(updateFeedField.getText());
        return settings;
    }

    @Override
    public boolean performOk() {
        AiSettings settings = stagedSettings();
        try {
            settings.save();
        } catch (Exception e) {
            MessageDialog.openError(getShell(), "AI",
                "Не удалось сохранить настройки: " + e.getMessage());
            return false;
        }

        // ключ сохраняется отдельно — в защищённое хранилище ОС, не в файл
        String key = apiKeyField == null ? "" : apiKeyField.getText().trim();
        if (!key.isEmpty()) {
            try {
                SecretStore.setApiKey(key);
                apiKeyField.setText("");
            } catch (Exception e) {
                MessageDialog.openError(getShell(), "AI",
                    "Не удалось сохранить ключ: " + e.getMessage());
                return false;
            }
        }
        AiService.reload();
        return true;
    }

    @Override
    protected void performDefaults() {
        if (AiService.getInstance().isSettingsLocked()) {
            return;
        }
        endpointField.setText("");
        modelField.setText("");
        timeoutSpinner.setSelection(120_000);
        turnsSpinner.setSelection(12);
        sensitiveTermsField.setText("");
        sendSchema.setSelection(true);
        insecureLoopback.setSelection(false);
        systemPromptField.setText("");
        apiKeyField.setText("");
        super.performDefaults();
    }
}
