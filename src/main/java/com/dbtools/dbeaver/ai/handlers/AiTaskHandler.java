package com.dbtools.dbeaver.ai.handlers;

import org.eclipse.core.commands.AbstractHandler;
import org.eclipse.core.commands.ExecutionEvent;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.jobs.Job;
import org.eclipse.jface.window.Window;
import org.eclipse.ui.IEditorPart;
import org.eclipse.ui.handlers.HandlerUtil;
import org.jkiss.dbeaver.runtime.DBWorkbench;
import com.dbtools.dbeaver.ai.AiService;
import com.dbtools.dbeaver.ai.ctx.EditorContext;
import com.dbtools.dbeaver.ai.ctx.SchemaContextBuilder;
import com.dbtools.dbeaver.ai.net.AiClient;
import com.dbtools.dbeaver.ai.net.AiException;
import com.dbtools.dbeaver.ai.policy.AiPolicy;
import com.dbtools.dbeaver.ai.sql.PromptFactory;
import com.dbtools.dbeaver.ai.sql.SqlRedactor;
import com.dbtools.dbeaver.ai.ui.AiChatView;
import com.dbtools.dbeaver.ai.ui.ContextPreviewDialog;

/**
 * Общий сценарий: контекст -> предпросмотр -> запрос -> ответ в журнал.
 * SQL никогда не выполняется: у плагина нет доступа к Statement.
 */
public abstract class AiTaskHandler extends AbstractHandler {

    protected abstract PromptFactory.Task task();

    protected abstract String title();

    /** Для генерации текст из редактора — это описание задачи, а не SQL. */
    protected boolean textIsInstruction() {
        return false;
    }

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
        String text = snapshot.getSql();
        if (text == null || text.isBlank()) {
            DBWorkbench.getPlatformUI().showError("AI",
                "Не удалось получить текст из редактора. Выделите фрагмент или откройте SQL-редактор.");
            return null;
        }

        String prepared = (textIsInstruction() || !policy.isMaskLiterals())
            ? text : SqlRedactor.mask(text);
        String schema = service.isSendSchema()
            ? SchemaContextBuilder.buildSchemaText(snapshot, policy.getMaxContextChars())
            : "";
        String prompt = textIsInstruction()
            ? PromptFactory.build(task(), schema, null, prepared)
            : PromptFactory.build(task(), schema, prepared, null);

        ContextPreviewDialog preview = new ContextPreviewDialog(
            HandlerUtil.getActiveShell(event), policy.getEndpoint(), prompt);
        if (preview.open() != Window.OK) {
            return null;
        }

        String connection = snapshot.getConnectionName();
        AiClient client = service.getClient();
        Job job = new Job("AI: " + title()) {
            @Override
            protected IStatus run(IProgressMonitor monitor) {
                try {
                    AiChatView.appendResult(title(), client.complete(connection, prompt));
                } catch (AiException e) {
                    AiChatView.appendResult("Ошибка: " + title(), e.getMessage());
                }
                return Status.OK_STATUS;
            }
        };
        job.setUser(true);
        job.schedule();
        return null;
    }
}
