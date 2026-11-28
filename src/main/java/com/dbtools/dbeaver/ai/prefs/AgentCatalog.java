package com.dbtools.dbeaver.ai.prefs;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import com.dbtools.dbeaver.ai.json.MiniJson;

/** Профили и навыки содержат только текст, используемый в инструкциях модели. */
public record AgentCatalog(List<Agent> agents, List<Skill> skills) {
    public static final String DEFAULT_ID = "default";
    public static final int MAX_NAME = 80;
    public static final int MAX_INSTRUCTIONS = 32_000;
    public static final Agent DEFAULT_AGENT = new Agent(DEFAULT_ID, "Ассистент", "", List.of());
    public static final AgentCatalog EMPTY = new AgentCatalog(List.of(), List.of());

    public record Agent(String id, String name, String duty, List<String> skillIds) {
        public Agent {
            id = validId(id);
            name = required(name, MAX_NAME);
            duty = lengthLimit(duty, MAX_INSTRUCTIONS);
            skillIds = List.copyOf(skillIds);
        }
    }

    public record Skill(String id, String name, String instructions) {
        public Skill {
            id = validId(id);
            name = required(name, MAX_NAME);
            instructions = required(instructions, MAX_INSTRUCTIONS);
        }
    }

    public AgentCatalog {
        Map<String, Skill> uniqueSkills = new LinkedHashMap<>();
        for (Skill skill : skills) {
            uniqueSkills.putIfAbsent(skill.id(), skill);
        }
        Map<String, Agent> uniqueAgents = new LinkedHashMap<>();
        for (Agent agent : agents) {
            if (!DEFAULT_ID.equals(agent.id())) {
                List<String> assigned = agent.skillIds().stream().filter(uniqueSkills::containsKey)
                    .distinct().toList();
                uniqueAgents.putIfAbsent(agent.id(), new Agent(agent.id(), agent.name(), agent.duty(), assigned));
            }
        }
        agents = List.copyOf(uniqueAgents.values());
        skills = List.copyOf(uniqueSkills.values());
    }

    public List<Agent> available() {
        List<Agent> result = new ArrayList<>();
        result.add(DEFAULT_AGENT);
        result.addAll(agents);
        return List.copyOf(result);
    }

    public Agent find(String id) {
        return agents.stream().filter(agent -> agent.id().equals(id)).findFirst().orElse(DEFAULT_AGENT);
    }

    public Agent initialAgent() {
        return find(BuiltInAgents.CODE_ID);
    }

    public String instructions(Agent agent) {
        if (DEFAULT_ID.equals(agent.id())) {
            return "";
        }
        StringBuilder prompt = new StringBuilder("Задача агента «").append(agent.name()).append("»\n");
        prompt.append(agent.duty());
        Map<String, Skill> byId = skills.stream().collect(Collectors.toMap(Skill::id, skill -> skill));
        for (String id : agent.skillIds()) {
            Skill skill = byId.get(id);
            if (skill != null) {
                prompt.append("\n\nНавык «").append(skill.name()).append("»\n").append(skill.instructions());
            }
        }
        return prompt.toString();
    }

    String encode() {
        var agentJson = agents.stream().map(agent -> "{\"id\":" + MiniJson.quote(agent.id())
            + ",\"name\":" + MiniJson.quote(agent.name()) + ",\"duty\":" + MiniJson.quote(agent.duty())
            + ",\"skills\":[" + agent.skillIds().stream().map(MiniJson::quote)
                .collect(Collectors.joining(",")) + "]}").collect(Collectors.joining(","));
        var skillJson = skills.stream().map(skill -> "{\"id\":" + MiniJson.quote(skill.id())
            + ",\"name\":" + MiniJson.quote(skill.name()) + ",\"instructions\":"
            + MiniJson.quote(skill.instructions()) + "}").collect(Collectors.joining(","));
        return "{\"agents\":[" + agentJson + "],\"skills\":[" + skillJson + "]}";
    }

    static AgentCatalog decode(String value) {
        if (value == null || value.isBlank()) {
            return EMPTY;
        }
        try {
            if (!(MiniJson.parse(value) instanceof Map<?, ?> data)) {
                return EMPTY;
            }
            List<Agent> agents = new ArrayList<>();
            List<Skill> skills = new ArrayList<>();
            if (data.get("agents") instanceof List<?> entries) {
                for (Object item : entries) {
                    if (item instanceof Map<?, ?> row) {
                        try {
                            List<String> ids = row.get("skills") instanceof List<?> selected
                                ? selected.stream().filter(String.class::isInstance).map(String.class::cast).toList()
                                : List.of();
                            agents.add(new Agent(string(row, "id"), string(row, "name"), string(row, "duty"), ids));
                        } catch (IllegalArgumentException e) {
                            // Некорректная запись в файле не мешает загрузить остальные профили.
                        }
                    }
                }
            }
            if (data.get("skills") instanceof List<?> entries) {
                for (Object item : entries) {
                    if (item instanceof Map<?, ?> row) {
                        try {
                            skills.add(new Skill(string(row, "id"), string(row, "name"), string(row, "instructions")));
                        } catch (IllegalArgumentException e) {
                            // Остальные навыки доступны.
                        }
                    }
                }
            }
            return new AgentCatalog(agents, skills);
        } catch (IllegalArgumentException e) {
            return EMPTY;
        }
    }

    private static String string(Map<?, ?> row, String key) {
        return row.get(key) instanceof String value ? value : "";
    }

    private static String validId(String value) {
        if (value == null || !value.matches("[A-Za-z0-9-]{1,64}")) {
            throw new IllegalArgumentException("Недопустимый идентификатор.");
        }
        return value;
    }

    private static String required(String value, int limit) {
        String text = lengthLimit(value, limit);
        if (text.isEmpty()) {
            throw new IllegalArgumentException("Заполните обязательные поля.");
        }
        return text;
    }

    private static String lengthLimit(String value, int limit) {
        String text = Objects.requireNonNullElse(value, "").strip();
        if (text.length() > limit) {
            throw new IllegalArgumentException("Текст длиннее " + limit + " символов.");
        }
        return text;
    }
}
