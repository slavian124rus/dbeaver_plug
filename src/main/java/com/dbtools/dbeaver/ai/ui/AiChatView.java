package com.dbtools.dbeaver.ai.ui;

import org.eclipse.jface.window.Window;
import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.StyledText;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Label;
import org.eclipse.ui.IViewPart;
import org.eclipse.ui.IWorkbenchPage;
import org.eclipse.ui.PartInitException;
import org.eclipse.ui.PlatformUI;
import org.eclipse.ui.part.ViewPart;
import org.jkiss.dbeaver.runtime.DBWorkbench;
import com.dbtools.dbeaver.ai.AiService;
import com.dbtools.dbeaver.ai.SecretStore;
import com.dbtools.dbeaver.ai.policy.AiPolicy;

public class AiChatView extends ViewPart {

    public static final String ID = "com.dbtools.dbeaver.ai.view.chat";

    private StyledText log;
    private Label status;

    @Override
    public void createPartControl(Composite parent) {
        parent.setLayout(new GridLayout(1, false));

        status = new Label(parent, SWT.WRAP);
        status.setLayoutData(new GridData(SWT.FILL, SWT.TOP, true, false));

        log = new StyledText(parent,
            SWT.BORDER | SWT.MULTI | SWT.V_SCROLL | SWT.H_SCROLL | SWT.READ_ONLY);
        log.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));

        Button reload = new Button(parent, SWT.PUSH);
        reload.setText("Перечитать политику");
        reload.addListener(SWT.Selection, event -> {
            AiService.reload();
            refreshStatus();
        });

        Button apiKey = new Button(parent, SWT.PUSH);
        apiKey.setText("Задать ключ API");
        apiKey.addListener(SWT.Selection, event -> {
            ApiKeyDialog dialog = new ApiKeyDialog(getSite().getShell());
            if (dialog.open() != Window.OK) {
                return;
            }
            try {
                SecretStore.setApiKey(dialog.getValue());
            } catch (Exception e) {
                DBWorkbench.getPlatformUI().showError("AI", "Не удалось сохранить ключ: "
                    + e.getMessage());
            }
        });

        refreshStatus();
    }

    private void refreshStatus() {
        AiPolicy policy = AiService.getInstance().getPolicy();
        if (policy.isEnabled()) {
            status.setText("Готово. Модель: " + policy.getModel()
                + " | сервер: " + policy.getEndpoint()
                + " | маскирование: " + (policy.isMaskLiterals() ? "вкл" : "выкл"));
        } else {
            status.setText("AI отключён: " + policy.getProblem());
        }
    }

    @Override
    public void setFocus() {
        if (log != null && !log.isDisposed()) {
            log.setFocus();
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
