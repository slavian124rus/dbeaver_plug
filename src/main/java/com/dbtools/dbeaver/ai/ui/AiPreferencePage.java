package com.dbtools.dbeaver.ai.ui;

import org.eclipse.jface.dialogs.MessageDialog;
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
    private Button maskLiterals;
    private Button sendSchema;
    private Button insecureLoopback;
    private Text systemPromptField;
    private Text updateFeedField;
    private Text apiKeyField;
    private Button showKey;
    private Label sourceLabel;
    private Label keyStateLabel;

    @Override
    public void init(IWorkbench workbench) {
        setPreferenceStore(null);
    }

    @Override
    protected Control createContents(Composite parent) {
        Composite root = new Composite(parent, SWT.NONE);
        root.setLayout(new GridLayout(2, false));

        sourceLabel = new Label(root, SWT.WRAP);
        GridData sourceData = new GridData(SWT.FILL, SWT.TOP, true, false);
        sourceData.horizontalSpan = 2;
        sourceLabel.setLayoutData(sourceData);

        endpointField = addText(root, "Адрес API (base_url, например https://plusvibeapi.com/v1):", 60);
        modelField = addText(root, "Модель (например gpt-5.6-luna):", 40);

        new Label(root, SWT.NONE).setText("Ключ API:");
        Composite keyRow = new Composite(root, SWT.NONE);
        keyRow.setLayout(new GridLayout(2, false));
        keyRow.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));

        apiKeyField = new Text(keyRow, SWT.BORDER | SWT.PASSWORD);
        GridData keyFieldData = new GridData(SWT.FILL, SWT.CENTER, true, false);
        keyFieldData.widthHint = 420;
        apiKeyField.setLayoutData(keyFieldData);

        showKey = new Button(keyRow, SWT.CHECK);
        showKey.setText("показать");
        showKey.addListener(SWT.Selection, event ->
            apiKeyField.setEchoChar(showKey.getSelection() ? '\0' : '\u2022'));

        new Label(root, SWT.NONE).setText("Таймаут, мс:");
        timeoutSpinner = new Spinner(root, SWT.BORDER);
        timeoutSpinner.setMinimum(1_000);
        timeoutSpinner.setMaximum(600_000);
        timeoutSpinner.setIncrement(5_000);

        new Label(root, SWT.NONE).setText("Глубина истории чата (сообщений):");
        turnsSpinner = new Spinner(root, SWT.BORDER);
        turnsSpinner.setMinimum(2);
        turnsSpinner.setMaximum(60);

        maskLiterals = addCheck(root,
            "Маскировать значения в SQL (литералы -> '', длинные числа -> ?)");
        sendSchema = addCheck(root,
            "Отправлять метаданные схемы (имена таблиц и колонок; строки данных не отправляются)");
        insecureLoopback = addCheck(root,
            "Разрешить http для 127.0.0.1 / localhost (только для локальной проверки)");

        new Label(root, SWT.NONE).setText("Системный промпт:");
        systemPromptField = new Text(root,
            SWT.BORDER | SWT.MULTI | SWT.V_SCROLL | SWT.WRAP);
        GridData promptData = new GridData(SWT.FILL, SWT.FILL, true, true);
        promptData.heightHint = 90;
        systemPromptField.setLayoutData(promptData);

        updateFeedField = addText(root,
            "Источник обновлений (папка на сетевом диске или URL latest.json):", 60);

        Composite feedRow = new Composite(root, SWT.NONE);
        GridData feedData = new GridData(SWT.END, SWT.CENTER, true, false);
        feedData.horizontalSpan = 2;
        feedRow.setLayoutData(feedData);
        feedRow.setLayout(new GridLayout(2, false));

        Button pickFeed = new Button(feedRow, SWT.PUSH);
        pickFeed.setText("Выбрать папку...");
        pickFeed.addListener(SWT.Selection, event -> pickUpdateFeed());

        Label feedHint = new Label(feedRow, SWT.NONE);
        feedHint.setText("(при ручной правке файла используйте / или \\\\)");

        keyStateLabel = new Label(root, SWT.WRAP);
        GridData keyData = new GridData(SWT.FILL, SWT.TOP, true, false);
        keyData.horizontalSpan = 2;
        keyStateLabel.setLayoutData(keyData);

        Composite actions = new Composite(root, SWT.NONE);
        GridData actionsData = new GridData(SWT.FILL, SWT.CENTER, true, false);
        actionsData.horizontalSpan = 2;
        actions.setLayoutData(actionsData);
        actions.setLayout(new GridLayout(3, false));

        Button clearKey = new Button(actions, SWT.PUSH);
        clearKey.setText("Удалить сохранённый ключ");
        clearKey.addListener(SWT.Selection, event -> clearApiKey());

        Button testButton = new Button(actions, SWT.PUSH);
        testButton.setText("Проверить подключение");
        testButton.addListener(SWT.Selection, event -> testConnection());

        Button pasteHint = new Button(actions, SWT.PUSH);
        pasteHint.setText("Вставить из буфера");
        pasteHint.addListener(SWT.Selection, event -> pasteFromClipboard());

        loadValues();
        return root;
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
        maskLiterals.setSelection(settings.isMaskLiterals());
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
        maskLiterals.setEnabled(!locked);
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
        try {
            SecretStore.clearApiKey();
            loadValues();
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
        applySettings();
        AiService.reload();
        AiService service = AiService.getInstance();
        if (!service.getPolicy().isEnabled()) {
            MessageDialog.openWarning(getShell(), "AI",
                "Настройки неполные: " + service.getPolicy().getProblem());
            return;
        }
        try {
            String reply = service.getClient().chat("preferences",
                java.util.List.of(com.dbtools.dbeaver.ai.net.ChatMessage.user(
                    "Ответь одним словом: ok")));
            MessageDialog.openInformation(getShell(), "AI",
                "Подключение работает. Ответ модели: " + reply);
        } catch (Exception e) {
            MessageDialog.openError(getShell(), "AI",
                "Не удалось подключиться: " + e.getMessage());
        }
    }

    private void applySettings() {
        AiSettings settings = AiSettings.load();
        boolean locked = AiService.getInstance().isSettingsLocked();
        if (!locked) {
            settings.setEndpoint(endpointField.getText());
            settings.setModel(modelField.getText());
            settings.setTimeoutMs(timeoutSpinner.getSelection());
            settings.setChatMaxTurns(turnsSpinner.getSelection());
            settings.setMaskLiterals(maskLiterals.getSelection());
            settings.setSendSchema(sendSchema.getSelection());
            settings.setAllowInsecureLoopback(insecureLoopback.getSelection());
            settings.setSystemPrompt(systemPromptField.getText());
        }
        settings.setUpdateFeed(updateFeedField.getText());
        try {
            settings.save();
        } catch (Exception e) {
            MessageDialog.openError(getShell(), "AI",
                "Не удалось сохранить настройки: " + e.getMessage());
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
            }
        }
    }

    @Override
    public boolean performOk() {
        applySettings();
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
        maskLiterals.setSelection(true);
        sendSchema.setSelection(true);
        insecureLoopback.setSelection(false);
        systemPromptField.setText("");
        apiKeyField.setText("");
        super.performDefaults();
    }
}
