package com.dbtools.dbeaver.ai.handlers;

import com.dbtools.dbeaver.ai.sql.PromptFactory;

public class FixQueryHandler extends AiTaskHandler {

    @Override
    protected PromptFactory.Task task() {
        return PromptFactory.Task.FIX;
    }

    @Override
    protected String title() {
        return "Исправление запроса";
    }
}
