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

/** Ввод ключа с маскированием. Значение не показывается и не логируется. */
public final class ApiKeyDialog extends Dialog {

    private Text field;

    public ApiKeyDialog(Shell parentShell) {
        super(parentShell);
    }

    @Override
    protected void configureShell(Shell shell) {
        super.configureShell(shell);
        shell.setText("AI: ключ API");
    }

    @Override
    protected Control createDialogArea(Composite parent) {
        Composite area = (Composite) super.createDialogArea(parent);
        area.setLayout(new GridLayout(1, false));

        Label hint = new Label(area, SWT.WRAP);
        hint.setText("Ключ сохраняется в защищённом хранилище ОС.\n"
            + "В файлы настроек и логи он не попадает.");

        field = new Text(area, SWT.BORDER | SWT.PASSWORD);
        GridData data = new GridData(SWT.FILL, SWT.CENTER, true, false);
        data.widthHint = 420;
        field.setLayoutData(data);
        return area;
    }

    public String getValue() {
        return field == null ? "" : field.getText();
    }

    @Override
    protected void createButtonsForButtonBar(Composite parent) {
        createButton(parent, IDialogConstants.OK_ID, "Сохранить", true);
        createButton(parent, IDialogConstants.CANCEL_ID,
            IDialogConstants.CANCEL_LABEL, false);
    }
}
