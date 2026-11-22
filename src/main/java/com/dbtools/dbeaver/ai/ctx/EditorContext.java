package com.dbtools.dbeaver.ai.ctx;

import org.eclipse.jface.text.IDocument;
import org.eclipse.jface.text.ITextSelection;
import org.eclipse.jface.viewers.ISelection;
import org.eclipse.ui.IEditorPart;
import org.eclipse.ui.texteditor.ITextEditor;
import org.jkiss.dbeaver.model.DBPContextProvider;
import org.jkiss.dbeaver.model.DBPDataSourceContainer;
import org.jkiss.dbeaver.model.exec.DBCExecutionContext;

/** Снимок состояния редактора: соединение, контекст выполнения и SQL. */
public final class EditorContext {

    private final DBCExecutionContext executionContext;
    private final DBPDataSourceContainer container;
    private final String sql;
    private final boolean selectionOnly;

    private EditorContext(DBCExecutionContext executionContext,
                          DBPDataSourceContainer container, String sql,
                          boolean selectionOnly) {
        this.executionContext = executionContext;
        this.container = container;
        this.sql = sql;
        this.selectionOnly = selectionOnly;
    }

    public static EditorContext from(IEditorPart editor) {
        DBCExecutionContext executionContext = null;
        if (editor instanceof DBPContextProvider) {
            executionContext = ((DBPContextProvider) editor).getExecutionContext();
        }
        DBPDataSourceContainer container = null;
        if (executionContext != null && executionContext.getDataSource() != null) {
            container = executionContext.getDataSource().getContainer();
        }
        String selected = selectionText(editor);
        String sql = selected != null ? selected : documentText(editor);
        return new EditorContext(executionContext, container, sql, selected != null);
    }

    /** Выделенный фрагмент или null. */
    public static String selectionText(IEditorPart editor) {
        if (!(editor instanceof ITextEditor)) {
            return null;
        }
        ITextEditor textEditor = (ITextEditor) editor;
        if (textEditor.getSelectionProvider() == null) {
            return null;
        }
        ISelection selection = textEditor.getSelectionProvider().getSelection();
        if (selection instanceof ITextSelection) {
            ITextSelection textSelection = (ITextSelection) selection;
            if (textSelection.getLength() > 0 && !textSelection.getText().isBlank()) {
                return textSelection.getText();
            }
        }
        return null;
    }

    /** Весь текст редактора или null. */
    public static String documentText(IEditorPart editor) {
        if (!(editor instanceof ITextEditor)) {
            return null;
        }
        ITextEditor textEditor = (ITextEditor) editor;
        IDocument document = textEditor.getDocumentProvider()
            .getDocument(textEditor.getEditorInput());
        return document == null ? null : document.get();
    }

    public DBCExecutionContext getExecutionContext() {
        return executionContext;
    }

    public DBPDataSourceContainer getContainer() {
        return container;
    }

    public String getSql() {
        return sql;
    }

    public boolean isSelectionOnly() {
        return selectionOnly;
    }

    public String getConnectionName() {
        return container == null ? "-" : container.getName();
    }

    /** Можно ли строить контекст схемы. */
    public boolean isConnected() {
        return container != null && container.isConnected();
    }
}
