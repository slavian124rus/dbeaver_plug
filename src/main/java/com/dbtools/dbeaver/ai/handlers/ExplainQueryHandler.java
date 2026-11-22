package com.dbtools.dbeaver.ai.handlers;

import com.dbtools.dbeaver.ai.sql.PromptFactory;

public class ExplainQueryHandler extends AiTaskHandler {

    @Override
    protected PromptFactory.Task task() {
        return PromptFactory.Task.EXPLAIN;
    }

    @Override
    protected String title() {
        return "Объяснение запроса";
    }
}
