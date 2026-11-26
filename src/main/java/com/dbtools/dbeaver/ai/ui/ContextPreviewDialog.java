package com.dbtools.dbeaver.ai.ui;

import org.eclipse.jface.dialogs.Dialog;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.jface.resource.JFaceResources;
import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Text;

/** Показывает ровно тот текст, который уйдёт в модель. Кнопки: Отправить / Отмена. */
public final class ContextPreviewDialog extends Dialog {

    private final String endpoint;
    private final String payload;
    private final boolean confirmation;
    private final String title;

    public ContextPreviewDialog(Shell parentShell, String endpoint, String payload) {
        this(parentShell, "Проверка контекста", endpoint, payload, true);
    }

    public static ContextPreviewDialog inspect(Shell parentShell, String title, String content) {
        return new ContextPreviewDialog(parentShell, title, "", content, false);
    }

    private ContextPreviewDialog(Shell parentShell, String title, String endpoint, String payload,
                                 boolean confirmation) {
        super(parentShell);
        this.title = title;
        this.endpoint = endpoint;
        this.payload = payload;
        this.confirmation = confirmation;
        setShellStyle(getShellStyle() | SWT.RESIZE | SWT.MAX);
    }

    @Override
    protected void configureShell(Shell shell) {
        super.configureShell(shell);
        shell.setText(title);
    }

    @Override
    protected Control createDialogArea(Composite parent) {
        Composite area = (Composite) super.createDialogArea(parent);
        area.setLayout(new GridLayout(1, false));

        Label info = new Label(area, SWT.WRAP);
        info.setText(confirmation ? "Сервер · " + endpoint + "\nПроверьте замаскированный контекст."
            : "Замаскированный текст для просмотра");

        Text text = new Text(area,
            SWT.MULTI | SWT.BORDER | SWT.V_SCROLL | SWT.H_SCROLL | SWT.READ_ONLY);
        text.setFont(JFaceResources.getTextFont());
        text.setText(payload);
        GridData data = new GridData(SWT.FILL, SWT.FILL, true, true);
        data.widthHint = 700;
        data.heightHint = 400;
        text.setLayoutData(data);
        return area;
    }

    @Override
    protected void createButtonsForButtonBar(Composite parent) {
        createButton(parent, IDialogConstants.OK_ID, confirmation ? "Отправить" : "Закрыть", true);
        if (confirmation) {
            createButton(parent, IDialogConstants.CANCEL_ID, "Отмена", false);
        }
    }
}
