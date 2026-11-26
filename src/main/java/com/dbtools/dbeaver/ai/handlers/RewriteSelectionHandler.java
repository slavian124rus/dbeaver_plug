package com.dbtools.dbeaver.ai.handlers;

import org.eclipse.core.commands.AbstractHandler;
import org.eclipse.core.commands.ExecutionEvent;
import org.eclipse.jface.window.Window;
import org.eclipse.ui.IEditorPart;
import org.eclipse.ui.handlers.HandlerUtil;
import org.jkiss.dbeaver.runtime.DBWorkbench;
import com.dbtools.dbeaver.ai.AiService;
import com.dbtools.dbeaver.ai.ctx.EditorContext;
import com.dbtools.dbeaver.ai.policy.AiPolicy;
import com.dbtools.dbeaver.ai.sql.CodeFences;
import com.dbtools.dbeaver.ai.sql.PromptFactory;
import com.dbtools.dbeaver.ai.sql.SqlRedactor;
import com.dbtools.dbeaver.ai.ui.AiChatView;
import com.dbtools.dbeaver.ai.ui.DiffDialog;
import com.dbtools.dbeaver.ai.ui.InstructionDialog;

/**
 * Правка выделенного фрагмента: пользователь сам показывает код, который хочет изменить.
 * Результат показывается в окне «до/после» и применяется только по кнопке.
 * Плагин не читает данные из БД — работает исключительно с текстом запроса.
 */
public class RewriteSelectionHandler extends AbstractHandler {

    @Override
    public Object execute(ExecutionEvent event) {
        AiService service = AiService.getInstance();
        AiPolicy policy = service.getPolicy();
        if (!policy.isEnabled()) {
            DBWorkbench.getPlatformUI().showError("AI недоступен", policy.getProblem());
            return null;
        }

        IEditorPart editor = HandlerUtil.getActiveEditor(event);
        EditorContext snapshot = EditorContext.from(editor);
        if (snapshot.getSelectionLength() <= 0) {
            DBWorkbench.getPlatformUI().showError("AI",
                "Выделите фрагмент кода, который нужно изменить.");
            return null;
        }

        final String fragment = snapshot.getSql();
        final int offset = snapshot.getSelectionOffset();
        final int length = snapshot.getSelectionLength();

        InstructionDialog instruction = new InstructionDialog(
            HandlerUtil.getActiveShell(event), fragment);
        if (instruction.open() != Window.OK) {
            return null;
        }

        SqlRedactor redactor = service.redactor();
        String prompt = PromptFactory.build(PromptFactory.Task.REWRITE, null, null,
            redactor.message(instruction.getValue())).strip();
        String masked = snapshot.maskedSql(redactor);
        AiChatView.runEditorTask(prompt, masked, snapshot,
            answer -> showDiff(editor, fragment, masked, CodeFences.strip(answer), offset, length));
        return null;
    }

    private void showDiff(IEditorPart editor, String before, String masked, String after,
                          int offset, int length) {
        boolean editorOpen = java.util.Arrays.stream(editor.getSite().getPage().getEditorReferences())
            .anyMatch(reference -> reference.getEditor(false) == editor);
        if (!editorOpen || editor.getSite().getShell().isDisposed()) {
            return;
        }
        boolean hasMasks = after.contains(SqlRedactor.MASK) || !masked.equals(before);
        DiffDialog dialog = new DiffDialog(editor.getSite().getShell(),
            "правка фрагмента", before, after, hasMasks ? null
                : result -> apply(editor, offset, length, before, result));
        dialog.open();
    }

    private void apply(IEditorPart editor, int offset, int length, String before, String text) {
        try {
            String document = EditorContext.documentText(editor);
            if (document == null || offset + length > document.length()
                    || !document.regionMatches(offset, before, 0, length)) {
                throw new IllegalStateException("Исходный фрагмент изменился. Запустите правку повторно.");
            }
            EditorContext.replaceRange(editor, offset, length, text);
        } catch (Exception e) {
            DBWorkbench.getPlatformUI().showError("AI",
                "Не удалось применить изменения: " + e.getMessage());
        }
    }
}
