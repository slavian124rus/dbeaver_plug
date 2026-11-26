package com.dbtools.dbeaver.ai.ui;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.eclipse.jface.dialogs.Dialog;
import org.eclipse.jface.dialogs.IDialogConstants;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.jface.window.Window;
import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.FileDialog;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Table;
import org.eclipse.swt.widgets.TableItem;
import org.eclipse.swt.widgets.Text;
import com.dbtools.dbeaver.ai.prefs.AgentCatalog;
import com.dbtools.dbeaver.ai.prefs.AgentCatalog.Agent;
import com.dbtools.dbeaver.ai.prefs.AgentCatalog.Skill;

final class ProfileSettings {
    private final Shell shell;
    private final boolean locked;
    private final List<Agent> agents = new ArrayList<>();
    private final List<Skill> skills = new ArrayList<>();
    private org.eclipse.swt.widgets.List agentList;
    private org.eclipse.swt.widgets.List skillList;

    ProfileSettings(Shell shell, AgentCatalog catalog, boolean locked) {
        this.shell = shell;
        this.locked = locked;
        agents.addAll(catalog.agents());
        skills.addAll(catalog.skills());
    }

    AgentCatalog values() {
        return new AgentCatalog(agents, skills);
    }

    void createAgentPage(Composite page) {
        agentList = list(page);
        agentList.setItems(agents.stream().map(Agent::name).toArray(String[]::new));
        Composite actions = actions(page, 3);
        add(actions, "Новый агент", () -> editAgent(-1));
        Button edit = add(actions, "Изменить", () -> editAgent(agentList.getSelectionIndex()));
        Button remove = add(actions, "Удалить", this::removeAgent);
        bindSelection(agentList, edit, remove);
        agentList.addListener(SWT.DefaultSelection, event -> {
            if (edit.isEnabled()) {
                editAgent(agentList.getSelectionIndex());
            }
        });
    }

    void createSkillPage(Composite page) {
        skillList = list(page);
        skillList.setItems(skills.stream().map(Skill::name).toArray(String[]::new));
        Composite actions = actions(page, 4);
        add(actions, "Новый навык", () -> editSkill(-1, "", ""));
        add(actions, "Импорт Markdown", this::importSkill);
        Button edit = add(actions, "Изменить", () -> editSkill(skillList.getSelectionIndex(), "", ""));
        Button remove = add(actions, "Удалить", this::removeSkill);
        bindSelection(skillList, edit, remove);
        skillList.addListener(SWT.DefaultSelection, event -> {
            if (edit.isEnabled()) {
                editSkill(skillList.getSelectionIndex(), "", "");
            }
        });
    }

    private org.eclipse.swt.widgets.List list(Composite page) {
        var list = new org.eclipse.swt.widgets.List(page, SWT.BORDER | SWT.V_SCROLL);
        GridData data = span(SWT.FILL);
        data.heightHint = 160;
        list.setLayoutData(data);
        return list;
    }

    private static Composite actions(Composite page, int count) {
        Composite actions = new Composite(page, SWT.NONE);
        GridLayout layout = new GridLayout(count, false);
        layout.marginWidth = 0;
        layout.marginHeight = 0;
        actions.setLayout(layout);
        actions.setLayoutData(span(SWT.TOP));
        return actions;
    }

    private static GridData span(int vertical) {
        GridData data = new GridData(SWT.FILL, vertical, true, vertical == SWT.FILL);
        data.horizontalSpan = 2;
        return data;
    }

    private Button add(Composite parent, String label, Runnable action) {
        Button button = new Button(parent, SWT.PUSH);
        button.setText(label);
        button.setEnabled(!locked);
        button.addListener(SWT.Selection, event -> action.run());
        return button;
    }

    private void bindSelection(org.eclipse.swt.widgets.List list, Button edit, Button remove) {
        Runnable refresh = () -> {
            boolean enabled = !locked && list.getSelectionIndex() >= 0;
            edit.setEnabled(enabled);
            remove.setEnabled(enabled);
        };
        refresh.run();
        list.addListener(SWT.Selection, event -> refresh.run());
    }

    private void editAgent(int index) {
        Agent current = index < 0 ? null : agents.get(index);
        EntryEditor dialog = new EntryEditor(shell, current == null ? "Новый агент" : "Настройки агента",
            true, current == null ? "" : current.name(), current == null ? "" : current.duty(),
            current == null ? List.of() : current.skillIds(), skills);
        if (dialog.open() == Window.OK) {
            Agent result = new Agent(current == null ? UUID.randomUUID().toString() : current.id(),
                dialog.name, dialog.instructions, dialog.selected);
            if (current == null) {
                agents.add(result);
            } else {
                agents.set(index, result);
            }
            updateList(agentList, agents.stream().map(Agent::name).toArray(String[]::new),
                current == null ? agents.size() - 1 : index);
        }
    }

    private void editSkill(int index, String initialName, String initialInstructions) {
        Skill current = index < 0 ? null : skills.get(index);
        EntryEditor dialog = new EntryEditor(shell, current == null ? "Новый навык" : "Настройки навыка",
            false, current == null ? initialName : current.name(),
            current == null ? initialInstructions : current.instructions(), List.of(), List.of());
        if (dialog.open() == Window.OK) {
            Skill result = new Skill(current == null ? UUID.randomUUID().toString() : current.id(),
                dialog.name, dialog.instructions);
            if (current == null) {
                skills.add(result);
            } else {
                skills.set(index, result);
            }
            updateList(skillList, skills.stream().map(Skill::name).toArray(String[]::new),
                current == null ? skills.size() - 1 : index);
        }
    }

    private void importSkill() {
        FileDialog picker = new FileDialog(shell, SWT.OPEN);
        picker.setText("Импорт навыка");
        picker.setFilterExtensions(new String[] {"*.md;*.markdown", "*.txt"});
        String selected = picker.open();
        if (selected == null) {
            return;
        }
        try {
            Path path = Path.of(selected);
            if (Files.size(path) > AgentCatalog.MAX_INSTRUCTIONS * 4L) {
                throw new IOException("Выберите файл до " + AgentCatalog.MAX_INSTRUCTIONS + " символов.");
            }
            String body = Files.readString(path, StandardCharsets.UTF_8).replaceFirst("^\\uFEFF", "");
            if (body.length() > AgentCatalog.MAX_INSTRUCTIONS) {
                throw new IOException("Навык длиннее " + AgentCatalog.MAX_INSTRUCTIONS + " символов.");
            }
            String fileName = path.getFileName().toString().replaceFirst("(?i)\\.(md|markdown|txt)$", "");
            if ("SKILL".equalsIgnoreCase(fileName) && path.getParent() != null
                    && path.getParent().getFileName() != null) {
                fileName = path.getParent().getFileName().toString();
            }
            editSkill(-1, fileName.substring(0, Math.min(fileName.length(), AgentCatalog.MAX_NAME)), body);
        } catch (IOException e) {
            MessageDialog.openError(shell, "Импорт навыка", e.getMessage());
        }
    }

    private void removeAgent() {
        int index = agentList.getSelectionIndex();
        if (index >= 0 && MessageDialog.openQuestion(shell, "Удалить агента",
                "Удалить профиль «" + agents.get(index).name() + "»? История диалогов останется доступна.")) {
            agents.remove(index);
            updateList(agentList, agents.stream().map(Agent::name).toArray(String[]::new),
                Math.min(index, agents.size() - 1));
        }
    }

    private void removeSkill() {
        int index = skillList.getSelectionIndex();
        if (index >= 0 && MessageDialog.openQuestion(shell, "Удалить навык",
                "Навык «" + skills.get(index).name() + "» будет удалён и отсоединён от агентов.")) {
            skills.remove(index);
            updateList(skillList, skills.stream().map(Skill::name).toArray(String[]::new),
                Math.min(index, skills.size() - 1));
        }
    }

    private static void updateList(org.eclipse.swt.widgets.List list, String[] labels, int selected) {
        list.setItems(labels);
        if (selected >= 0) {
            list.select(selected);
        }
        list.notifyListeners(SWT.Selection, new org.eclipse.swt.widgets.Event());
    }

    private static final class EntryEditor extends Dialog {
        private final String title;
        private final boolean agent;
        private final List<Skill> skills;
        private String name;
        private String instructions;
        private List<String> selected;
        private Text nameField;
        private Text instructionsField;
        private Table options;
        private Label validation;

        EntryEditor(Shell shell, String title, boolean agent, String name, String instructions,
                    List<String> selected, List<Skill> skills) {
            super(shell);
            this.title = title;
            this.agent = agent;
            this.name = name;
            this.instructions = instructions;
            this.selected = selected;
            this.skills = skills;
            setShellStyle(getShellStyle() | SWT.RESIZE);
        }

        @Override
        protected void configureShell(Shell shell) {
            super.configureShell(shell);
            shell.setText(title);
        }

        @Override
        protected Control createDialogArea(Composite parent) {
            Composite area = (Composite) super.createDialogArea(parent);
            new Label(area, SWT.NONE).setText("Название");
            nameField = new Text(area, SWT.BORDER);
            nameField.setTextLimit(AgentCatalog.MAX_NAME);
            nameField.setText(name);
            nameField.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
            new Label(area, SWT.NONE).setText(agent ? "Задача и инструкции агента" : "Текст навыка");
            instructionsField = new Text(area, SWT.BORDER | SWT.V_SCROLL | SWT.MULTI | SWT.WRAP);
            instructionsField.setTextLimit(AgentCatalog.MAX_INSTRUCTIONS);
            instructionsField.setText(instructions);
            GridData editor = new GridData(SWT.FILL, SWT.FILL, true, true);
            editor.widthHint = 510;
            editor.heightHint = 175;
            instructionsField.setLayoutData(editor);
            if (agent && !skills.isEmpty()) {
                new Label(area, SWT.NONE).setText("Подключённые навыки");
                options = new Table(area, SWT.BORDER | SWT.CHECK | SWT.V_SCROLL);
                GridData data = new GridData(SWT.FILL, SWT.TOP, true, false);
                data.heightHint = 105;
                options.setLayoutData(data);
                for (Skill skill : skills) {
                    TableItem item = new TableItem(options, SWT.NONE);
                    item.setText(skill.name());
                    item.setData(skill.id());
                    item.setChecked(selected.contains(skill.id()));
                }
            }
            validation = new Label(area, SWT.NONE);
            validation.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
            return area;
        }

        @Override
        protected void createButtonsForButtonBar(Composite parent) {
            createButton(parent, IDialogConstants.OK_ID, "Сохранить", true);
            createButton(parent, IDialogConstants.CANCEL_ID, "Отмена", false);
        }

        @Override
        protected void okPressed() {
            name = nameField.getText().strip();
            instructions = instructionsField.getText().strip();
            selected = options == null ? List.of() : Arrays.stream(options.getItems())
                .filter(TableItem::getChecked).map(item -> (String) item.getData()).toList();
            if (name.isBlank() || (instructions.isBlank() && selected.isEmpty())) {
                validation.setText("Введите название и инструкции или выберите навык.");
                return;
            }
            super.okPressed();
        }
    }
}
