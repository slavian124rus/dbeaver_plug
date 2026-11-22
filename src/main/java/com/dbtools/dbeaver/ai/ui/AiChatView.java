package com.dbtools.dbeaver.ai.ui;

import java.util.ArrayList;
import java.util.List;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.jface.preference.PreferenceDialog;
import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.StyledText;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Text;
import org.eclipse.ui.IEditorPart;
import org.eclipse.ui.IViewPart;
import org.eclipse.ui.IWorkbenchPage;
import org.eclipse.ui.PartInitException;
import org.eclipse.ui.PlatformUI;
import org.eclipse.ui.dialogs.PreferencesUtil;
import org.eclipse.ui.part.ViewPart;
import org.jkiss.dbeaver.runtime.DBWorkbench;
import com.dbtools.dbeaver.ai.AiService;
import com.dbtools.dbeaver.ai.AiVersion;
import com.dbtools.dbeaver.ai.ctx.EditorContext;
import com.dbtools.dbeaver.ai.ctx.SchemaContextBuilder;
import com.dbtools.dbeaver.ai.net.ChatMessage;
import com.dbtools.dbeaver.ai.policy.AiPolicy;
import com.dbtools.dbeaver.ai.sql.PromptFactory;
import com.dbtools.dbeaver.ai.sql.SqlRedactor;
import com.dbtools.dbeaver.ai.update.UpdateChecker;

/**
 * Вкладка AI Assistant: свободный чат с моделью.
 * Контекст (выделенный код, схема) прикладывается только по галочкам и виден в предпросмотре.
 */
public class AiChatView extends ViewPart {

    public static final String ID = "com.dbtools.dbeaver.ai.view.chat";

    private StyledText log;
    private Label status;
    private Text input;
    private Button attachSelection;
    private Button attachSchema;
    private Button askButton;

    private final List<ChatMessage> history = new ArrayList<>();

    @Override
    public void createPartControl(Composite parent) {
        parent.setLayout(new GridLayout(1, false));

        status = new Label(parent, SWT.WRAP);
        status.setLayoutData(new GridData(SWT.FILL, SWT.TOP, true, false));

        log = new StyledText(parent,
            SWT.BORDER | SWT.MULTI | SWT.V_SCROLL | SWT.H_SCROLL | SWT.READ_ONLY);
        log.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));

        Composite attach = new Composite(parent, SWT.NONE);
        attach.setLayout(new GridLayout(3, false));
        attach.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));

        attachSelection = new Button(attach, SWT.CHECK);
        attachSelection.setText("выделенный код");
        attachSelection.setSelection(true);

        attachSchema = new Button(attach, SWT.CHECK);
        attachSchema.setText("схема (имена таблиц)");

        Label hint = new Label(attach, SWT.NONE);
        hint.setText("Ctrl+Enter — отправить");

        input = new Text(parent, SWT.BORDER | SWT.MULTI | SWT.V_SCROLL | SWT.WRAP);
        GridData inputData = new GridData(SWT.FILL, SWT.CENTER, true, false);
        inputData.heightHint = 70;
        input.setLayoutData(inputData);
        input.addListener(SWT.KeyDown, event -> {
            if (event.keyCode == SWT.CR && (event.stateMask & SWT.CTRL) != 0) {
                event.doit = false;
                send();
            }
        });

        Composite buttons = new Composite(parent, SWT.NONE);
        buttons.setLayout(new GridLayout(5, false));
        buttons.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));

        askButton = new Button(buttons, SWT.PUSH);
        askButton.setText("Спросить");
        askButton.addListener(SWT.Selection, event -> send());

        Button newDialog = new Button(buttons, SWT.PUSH);
        newDialog.setText("Новый диалог");
        newDialog.addListener(SWT.Selection, event -> {
            history.clear();
            log.setText("");
            refreshStatus();
        });

        Button settings = new Button(buttons, SWT.PUSH);
        settings.setText("Настройки");
        settings.addListener(SWT.Selection, event -> openPreferences());

        Button checkUpdate = new Button(buttons, SWT.PUSH);
        checkUpdate.setText("Проверить обновления");
        checkUpdate.addListener(SWT.Selection, event -> checkUpdates());

        Button reload = new Button(buttons, SWT.PUSH);
        reload.setText("Перечитать настройки");
        reload.addListener(SWT.Selection, event -> {
            AiService.reload();
            refreshStatus();
        });

        attachSchema.setSelection(AiService.getInstance().isSendSchema());
        refreshStatus();
    }

    private void send() {
        AiService service = AiService.getInstance();
        AiPolicy policy = service.getPolicy();
        if (!policy.isEnabled()) {
            DBWorkbench.getPlatformUI().showError("AI недоступен", policy.getProblem());
            return;
        }
        String question = input.getText() == null ? "" : input.getText().trim();
        if (question.isEmpty()) {
            DBWorkbench.getPlatformUI().showError("AI", "Введите вопрос.");
            return;
        }

        IEditorPart editor = activeEditor();
        EditorContext snapshot = editor == null ? null : EditorContext.from(editor);
        String code = null;
        if (attachSelection.getSelection() && snapshot != null
                && snapshot.getSelectionLength() > 0) {
            code = policy.isMaskLiterals() ? SqlRedactor.mask(snapshot.getSql()) : snapshot.getSql();
        }
        String schema = null;
        if (attachSchema.getSelection() && snapshot != null && snapshot.isConnected()) {
            schema = SchemaContextBuilder.buildSchemaText(snapshot, policy.getMaxContextChars());
        }

        String userContent = PromptFactory.composeChat(question, code, schema);

        // предпросмотр обязателен, когда вместе с вопросом уходит код или схема
        if (code != null || schema != null) {
            ContextPreviewDialog preview = new ContextPreviewDialog(
                getSite().getShell(), policy.getEndpoint(), userContent);
            if (preview.open() != org.eclipse.jface.window.Window.OK) {
                return;
            }
        }

        append("Вы", userContent);
        input.setText("");
        addHistory(ChatMessage.user(userContent), policy, service);
        askButton.setEnabled(false);

        String connection = snapshot == null ? "-" : snapshot.getConnectionName();
        Job job = new Job("AI: запрос") {
            @Override
            protected IStatus run(IProgressMonitor monitor) {
                try {
                    String answer = service.getClient().chat(connection, new ArrayList<>(history));
                    Display.getDefault().asyncExec(() -> {
                        append("Модель", answer);
                        history.add(ChatMessage.assistant(answer));
                        askButton.setEnabled(true);
                    });
                } catch (Exception e) {
                    Display.getDefault().asyncExec(() -> {
                        append("Ошибка", e.getMessage());
                        askButton.setEnabled(true);
                    });
                }
                return Status.OK_STATUS;
            }
        };
        job.setUser(true);
        job.schedule();
    }

    private void addHistory(ChatMessage message, AiPolicy policy, AiService service) {
        if (history.isEmpty() && policy.getSystemPrompt() != null
                && !policy.getSystemPrompt().isBlank()) {
            history.add(ChatMessage.system(policy.getSystemPrompt()));
        }
        history.add(message);
        int limit = Math.max(2, service.getSettings().getChatMaxTurns());
        while (history.size() > limit) {
            int removable = history.get(0).getRole().equals(ChatMessage.SYSTEM) ? 1 : 0;
            history.remove(removable);
        }
    }

    private IEditorPart activeEditor() {
        if (PlatformUI.getWorkbench().getActiveWorkbenchWindow() == null) {
            return null;
        }
        IWorkbenchPage page =
            PlatformUI.getWorkbench().getActiveWorkbenchWindow().getActivePage();
        return page == null ? null : page.getActiveEditor();
    }

    private void openPreferences() {
        PreferenceDialog dialog = PreferencesUtil.createPreferenceDialogOn(
            getSite().getShell(), "com.dbtools.dbeaver.ai.prefs.page",
            new String[] {"com.dbtools.dbeaver.ai.prefs.page"}, null);
        dialog.open();
        AiService.reload();
        refreshStatus();
    }

    private void checkUpdates() {
        AiService service = AiService.getInstance();
        String feed = service.getSettings().getUpdateFeed();
        UpdateChecker.Result result = UpdateChecker.check(AiVersion.current(), feed);
        append("Обновления", result.getMessage());
        if (result.isNewer()) {
            DBWorkbench.getPlatformUI().showNotification("AI Assistant",
                result.getMessage(), false, null);
        }
    }

    private void refreshStatus() {
        AiService service = AiService.getInstance();
        AiPolicy policy = service.getPolicy();
        if (policy.isEnabled()) {
            status.setText("Готово. Модель: " + policy.getModel()
                + " | сервер: " + policy.getEndpoint()
                + " | маскирование: " + (policy.isMaskLiterals() ? "вкл" : "выкл")
                + " | схема: " + (service.isSendSchema() ? "да" : "нет")
                + " | версия: " + AiVersion.current()
                + (service.isSettingsLocked() ? " | настройки заблокированы админом" : ""));
        } else {
            status.setText("AI отключён: " + policy.getProblem()
                + "  (Настройки -> AI Assistant)");
        }
    }

    @Override
    public void setFocus() {
        if (input != null && !input.isDisposed()) {
            input.setFocus();
        }
    }

    /** Дописывает блок в журнал, открывая вкладку при необходимости. */
    public static void appendResult(String title, String text) {
        Display.getDefault().asyncExec(() -> {
            IViewPart part = showView();
            if (part instanceof AiChatView) {
                ((AiChatView) part).append(title, text);
            }
        });
    }

    private static IViewPart showView() {
        if (PlatformUI.getWorkbench().getActiveWorkbenchWindow() == null) {
            return null;
        }
        IWorkbenchPage page =
            PlatformUI.getWorkbench().getActiveWorkbenchWindow().getActivePage();
        if (page == null) {
            return null;
        }
        try {
            return page.showView(ID);
        } catch (PartInitException e) {
            return null;
        }
    }

    private void append(String title, String text) {
        if (log == null || log.isDisposed()) {
            return;
        }
        log.append("\n=== " + title + " ===\n" + text + "\n");
        refreshStatus();
    }
}
