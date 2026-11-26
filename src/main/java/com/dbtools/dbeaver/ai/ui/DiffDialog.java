package com.dbtools.dbeaver.ai.ui;

import java.util.List;
import java.util.function.Consumer;
import org.eclipse.jface.dialogs.Dialog;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.StyleRange;
import org.eclipse.swt.custom.StyledText;
import org.eclipse.swt.graphics.Font;
import org.eclipse.swt.graphics.FontData;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import com.dbtools.dbeaver.ai.sql.LineDiff;

/**
 * Окно «до/после»: показывает построчный diff и применяет результат в редактор
 * только по явному нажатию «Применить». Данные БД здесь не участвуют — только код.
 */
public final class DiffDialog extends Dialog {

    private final String title;
    private final String before;
    private final String after;
    private final Consumer<String> onApply;

    public DiffDialog(Shell parentShell, String title, String before, String after,
                      Consumer<String> onApply) {
        super(parentShell);
        this.title = title;
        this.before = before == null ? "" : before;
        this.after = after == null ? "" : after;
        this.onApply = onApply;
        setShellStyle(getShellStyle() | SWT.RESIZE | SWT.MAX);
    }

    @Override
    protected void configureShell(Shell shell) {
        super.configureShell(shell);
        shell.setText("AI: " + title + " — до/после");
    }

    @Override
    protected Control createDialogArea(Composite parent) {
        Composite area = (Composite) super.createDialogArea(parent);
        area.setLayout(new GridLayout(1, false));

        List<LineDiff.Line> lines = LineDiff.diff(before, after);
        int added = LineDiff.count(lines, LineDiff.Op.ADDED);
        int removed = LineDiff.count(lines, LineDiff.Op.REMOVED);

        Label stats = new Label(area, SWT.WRAP);
        stats.setText("Строк добавлено: " + added + ", удалено: " + removed
            + ". Зелёные строки появятся, красные — исчезнут.");

        StyledText text = new StyledText(area,
            SWT.BORDER | SWT.MULTI | SWT.V_SCROLL | SWT.H_SCROLL | SWT.READ_ONLY);
        text.setText(LineDiff.render(lines));
        GridData data = new GridData(SWT.FILL, SWT.FILL, true, true);
        data.widthHint = 900;
        data.heightHint = 460;
        text.setLayoutData(data);
        applyFont(text);
        colorize(text, lines);

        Label hint = new Label(area, SWT.WRAP);
        hint.setText(onApply == null
            ? "В запросе или ответе есть маски. Проверьте значения перед переносом изменений в редактор."
            : "«Применить» заменит выделенный фрагмент в редакторе.");
        return area;
    }

    private void applyFont(StyledText text) {
        FontData[] existing = text.getFont().getFontData();
        if (existing.length > 0) {
            FontData mono = new FontData(existing[0].getName(), existing[0].getHeight(),
                SWT.NORMAL);
            Font font = new Font(text.getDisplay(), mono);
            text.setFont(font);
            text.addDisposeListener(event -> font.dispose());
        }
    }

    private void colorize(StyledText text, List<LineDiff.Line> lines) {
        int offset = 0;
        for (LineDiff.Line line : lines) {
            int length = line.getText().length() + 2;
            if (line.getOp() != LineDiff.Op.SAME) {
                StyleRange style = new StyleRange();
                style.start = offset;
                style.length = Math.min(length, Math.max(0, text.getCharCount() - offset));
                style.foreground = text.getDisplay().getSystemColor(
                    line.getOp() == LineDiff.Op.ADDED ? SWT.COLOR_DARK_GREEN : SWT.COLOR_RED);
                if (style.length > 0) {
                    text.setStyleRange(style);
                }
            }
            offset += length + 1;
        }
    }

    @Override
    protected void createButtonsForButtonBar(Composite parent) {
        if (onApply != null) {
            createButton(parent, IDialogConstants.OK_ID, "Применить", true);
        }
        createButton(parent, IDialogConstants.CANCEL_ID, "Закрыть", onApply == null);
    }

    @Override
    protected void okPressed() {
        if (onApply != null) {
            onApply.accept(after);
        }
        super.okPressed();
    }
}
