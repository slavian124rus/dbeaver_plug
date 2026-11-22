package com.dbtools.dbeaver.ai.handlers;

import com.dbtools.dbeaver.ai.sql.PromptFactory;

public class GenerateSqlHandler extends AiTaskHandler {

    @Override
    protected PromptFactory.Task task() {
        return PromptFactory.Task.GENERATE;
    }

    @Override
    protected String title() {
        return "Генерация SQL";
    }

    @Override
    protected boolean textIsInstruction() {
        return true;
    }
}
