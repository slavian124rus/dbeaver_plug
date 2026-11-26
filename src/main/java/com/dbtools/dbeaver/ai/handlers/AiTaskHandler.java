package com.dbtools.dbeaver.ai.handlers;

import org.eclipse.core.commands.AbstractHandler;
import org.eclipse.core.commands.ExecutionEvent;
import org.eclipse.ui.IEditorPart;
import org.eclipse.ui.handlers.HandlerUtil;
import org.jkiss.dbeaver.runtime.DBWorkbench;
import com.dbtools.dbeaver.ai.AiService;
import com.dbtools.dbeaver.ai.ctx.EditorContext;
import com.dbtools.dbeaver.ai.policy.AiPolicy;
import com.dbtools.dbeaver.ai.sql.PromptFactory;
import com.dbtools.dbeaver.ai.ui.AiChatView;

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

        var redactor = service.redactor();
        String instruction = textIsInstruction() ? snapshot.maskedSql(redactor, false) : null;
        String code = textIsInstruction() ? null : snapshot.maskedSql(redactor);
        String prompt = title() + "\n\n" + PromptFactory.build(task(), null, null, instruction).strip();
        AiChatView.runEditorTask(prompt, code, snapshot, null);
        return null;
    }
}
