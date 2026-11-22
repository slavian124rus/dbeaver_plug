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

/** Ввод задания для правки выделенного фрагмента. */
public final class InstructionDialog extends Dialog {

    private final String selectionPreview;
    private Text field;
    private String value = "";

    public InstructionDialog(Shell parentShell, String selectionPreview) {
        super(parentShell);
        this.selectionPreview = selectionPreview == null ? "" : selectionPreview;
        setShellStyle(getShellStyle() | SWT.RESIZE);
    }

    @Override
    protected void configureShell(Shell shell) {
        super.configureShell(shell);
        shell.setText("AI: изменить выделенный фрагмент");
    }

    @Override
    protected Control createDialogArea(Composite parent) {
        Composite area = (Composite) super.createDialogArea(parent);
        area.setLayout(new GridLayout(1, false));

        Label hint = new Label(area, SWT.WRAP);
        hint.setText("Что сделать с выделенным кодом? Например: "
            + "«добавь фильтр по дате», «перепиши через JOIN», «убери подзапрос».");

        Text preview = new Text(area, SWT.BORDER | SWT.MULTI | SWT.READ_ONLY | SWT.V_SCROLL);
        preview.setText(selectionPreview);
        GridData previewData = new GridData(SWT.FILL, SWT.TOP, true, false);
        previewData.heightHint = 120;
        preview.setLayoutData(previewData);

        field = new Text(area, SWT.BORDER | SWT.MULTI | SWT.V_SCROLL | SWT.WRAP);
        GridData data = new GridData(SWT.FILL, SWT.FILL, true, true);
        data.heightHint = 80;
        field.setLayoutData(data);
        field.setFocus();

        return area;
    }

    public String getValue() {
        return value;
    }

    @Override
    protected void okPressed() {
        value = field == null ? "" : field.getText().trim();
        if (value.isEmpty()) {
            return;
        }
        super.okPressed();
    }

    @Override
    protected void createButtonsForButtonBar(Composite parent) {
        createButton(parent, IDialogConstants.OK_ID, "Сгенерировать", true);
        createButton(parent, IDialogConstants.CANCEL_ID,
            IDialogConstants.CANCEL_LABEL, false);
    }
}
