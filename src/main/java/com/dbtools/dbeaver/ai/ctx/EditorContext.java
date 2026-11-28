package com.dbtools.dbeaver.ai.ctx;

import org.eclipse.jface.text.IDocument;
import org.eclipse.jface.text.ITextSelection;
import org.eclipse.jface.viewers.ISelection;
import org.eclipse.ui.IEditorPart;
import org.eclipse.ui.texteditor.ITextEditor;
import org.jkiss.dbeaver.model.DBPContextProvider;
import org.jkiss.dbeaver.model.exec.DBCExecutionContext;
import com.dbtools.dbeaver.ai.sql.SqlRedactor;

/** Снимок состояния редактора: соединение, контекст выполнения и SQL. */
public final class EditorContext {

    private final DBCExecutionContext executionContext;
    private final String sql;
    private final String document;
    private final boolean selectionOnly;
    private final int selectionOffset;
    private final int selectionLength;

    private EditorContext(DBCExecutionContext executionContext, String sql, String document,
                          boolean selectionOnly, int selectionOffset, int selectionLength) {
        this.executionContext = executionContext;
        this.sql = sql;
        this.document = document;
        this.selectionOnly = selectionOnly;
        this.selectionOffset = selectionOffset;
        this.selectionLength = selectionLength;
    }

    public static EditorContext from(IEditorPart editor) {
        DBCExecutionContext executionContext = null;
        if (editor instanceof DBPContextProvider) {
            executionContext = ((DBPContextProvider) editor).getExecutionContext();
        }
        String selected = selectionText(editor);
        String document = documentText(editor);
        int[] range = selectionRange(editor);
        return new EditorContext(executionContext, selected != null ? selected : document,
            document, selected != null,
            range[0], range[1]);
    }

    /** {offset, length} выделения; при отсутствии выделения length = 0. */
    public static int[] selectionRange(IEditorPart editor) {
        if (!(editor instanceof ITextEditor)) {
            return new int[] {0, 0};
        }
        ITextEditor textEditor = (ITextEditor) editor;
        if (textEditor.getSelectionProvider() == null) {
            return new int[] {0, 0};
        }
        ISelection selection = textEditor.getSelectionProvider().getSelection();
        if (selection instanceof ITextSelection) {
            ITextSelection textSelection = (ITextSelection) selection;
            if (textSelection.getLength() > 0) {
                return new int[] {textSelection.getOffset(), textSelection.getLength()};
            }
        }
        return new int[] {0, 0};
    }

    /**
     * Заменяет фрагмент документа и выделяет новый текст.
     * Вызывать только из UI-потока.
     */
    public static void replaceRange(IEditorPart editor, int offset, int length,
                                    String newText) throws Exception {
        if (!(editor instanceof ITextEditor)) {
            throw new IllegalStateException("Активный редактор не поддерживает правку текста");
        }
        ITextEditor textEditor = (ITextEditor) editor;
        IDocument document = textEditor.getDocumentProvider()
            .getDocument(textEditor.getEditorInput());
        if (document == null) {
            throw new IllegalStateException("Не удалось получить документ редактора");
        }
        int safeOffset = Math.max(0, Math.min(offset, document.getLength()));
        int safeLength = Math.max(0, Math.min(length, document.getLength() - safeOffset));
        document.replace(safeOffset, safeLength, newText == null ? "" : newText);
        textEditor.selectAndReveal(safeOffset, newText == null ? 0 : newText.length());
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

    public String getSql() {
        return sql;
    }

    public String maskedSql(SqlRedactor redactor) {
        return maskedSql(redactor, true);
    }

    public String maskedSql(SqlRedactor redactor, boolean preserveIdentifiers) {
        boolean postgres = preserveIdentifiers && MetadataContext.isPostgres(executionContext);
        boolean mysql = MetadataContext.isMysql(executionContext);
        return selectionOnly && document != null
            ? redactor.selection(document, selectionOffset, selectionLength, postgres, mysql)
            : redactor.sql(sql, postgres, mysql);
    }

    public boolean isSelectionOnly() {
        return selectionOnly;
    }

    public int getSelectionOffset() {
        return selectionOffset;
    }

    public int getSelectionLength() {
        return selectionLength;
    }

}
