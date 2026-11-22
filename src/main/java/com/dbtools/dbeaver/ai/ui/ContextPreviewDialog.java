package com.dbtools.dbeaver.ai.ui;

import org.eclipse.jface.dialogs.Dialog;
import org.eclipse.jface.dialogs.IDialogConstants;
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

    public ContextPreviewDialog(Shell parentShell, String endpoint, String payload) {
        super(parentShell);
        this.endpoint = endpoint;
        this.payload = payload;
    }

    @Override
    protected void configureShell(Shell shell) {
        super.configureShell(shell);
        shell.setText("AI: что будет отправлено");
    }

    @Override
    protected Control createDialogArea(Composite parent) {
        Composite area = (Composite) super.createDialogArea(parent);
        area.setLayout(new GridLayout(1, false));

        Label info = new Label(area, SWT.WRAP);
        info.setText("Сервер: " + endpoint
            + "\nРазмер: " + payload.length() + " символов"
            + "\nПроверьте текст перед отправкой.");

        Text text = new Text(area,
            SWT.MULTI | SWT.BORDER | SWT.V_SCROLL | SWT.H_SCROLL | SWT.READ_ONLY);
        text.setText(payload);
        GridData data = new GridData(SWT.FILL, SWT.FILL, true, true);
        data.widthHint = 700;
        data.heightHint = 400;
        text.setLayoutData(data);
        return area;
    }

    @Override
    protected void createButtonsForButtonBar(Composite parent) {
        createButton(parent, IDialogConstants.OK_ID, "Отправить", true);
        createButton(parent, IDialogConstants.CANCEL_ID,
            IDialogConstants.CANCEL_LABEL, false);
    }

    public boolean isApproved() {
        return getReturnCode() == IDialogConstants.OK_ID;
    }
}
