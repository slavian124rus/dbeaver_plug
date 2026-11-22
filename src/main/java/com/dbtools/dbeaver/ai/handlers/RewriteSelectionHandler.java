package com.dbtools.dbeaver.ai.handlers;

import org.eclipse.core.commands.AbstractHandler;
import org.eclipse.core.commands.ExecutionEvent;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.jface.window.Window;
import org.eclipse.swt.widgets.Display;
import org.eclipse.ui.IEditorPart;
import org.eclipse.ui.handlers.HandlerUtil;
import org.jkiss.dbeaver.runtime.DBWorkbench;
import com.dbtools.dbeaver.ai.AiService;
import com.dbtools.dbeaver.ai.ctx.EditorContext;
import com.dbtools.dbeaver.ai.ctx.SchemaContextBuilder;
import com.dbtools.dbeaver.ai.net.AiClient;
import com.dbtools.dbeaver.ai.net.AiException;
import com.dbtools.dbeaver.ai.policy.AiPolicy;
import com.dbtools.dbeaver.ai.sql.CodeFences;
import com.dbtools.dbeaver.ai.sql.PromptFactory;
import com.dbtools.dbeaver.ai.ui.ContextPreviewDialog;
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

        String schema = service.isSendSchema()
            ? SchemaContextBuilder.buildSchemaText(snapshot, policy.getMaxContextChars())
            : "";
        String prompt = PromptFactory.buildRewrite(schema, fragment,
            instruction.getValue());

        ContextPreviewDialog preview = new ContextPreviewDialog(
            HandlerUtil.getActiveShell(event), policy.getEndpoint(), prompt);
        if (preview.open() != Window.OK) {
            return null;
        }

        String connection = snapshot.getConnectionName();
        AiClient client = service.getClient();
        Job job = new Job("AI: правка фрагмента") {
            @Override
            protected IStatus run(IProgressMonitor monitor) {
                try {
                    String answer = client.chat(connection,
                        java.util.List.of(
                            com.dbtools.dbeaver.ai.net.ChatMessage.system(
                                policy.getSystemPrompt() == null
                                    ? "Ты редактируешь SQL." : policy.getSystemPrompt()),
                            com.dbtools.dbeaver.ai.net.ChatMessage.user(prompt)));
                    String replacement = CodeFences.strip(answer);
                    Display.getDefault().asyncExec(() ->
                        showDiff(editor, fragment, replacement, offset, length));
                } catch (AiException e) {
                    DBWorkbench.getPlatformUI().showError("AI", e.getMessage());
                }
                return Status.OK_STATUS;
            }
        };
        job.setUser(true);
        job.schedule();
        return null;
    }

    private void showDiff(IEditorPart editor, String before, String after,
                          int offset, int length) {
        DiffDialog dialog = new DiffDialog(editor.getSite().getShell(),
            "правка фрагмента", before, after,
            result -> apply(editor, offset, length, result));
        dialog.open();
    }

    private void apply(IEditorPart editor, int offset, int length, String text) {
        try {
            EditorContext.replaceRange(editor, offset, length, text);
        } catch (Exception e) {
            DBWorkbench.getPlatformUI().showError("AI",
                "Не удалось применить изменения: " + e.getMessage());
        }
    }
}
