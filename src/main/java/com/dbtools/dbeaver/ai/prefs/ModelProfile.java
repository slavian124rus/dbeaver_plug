package com.dbtools.dbeaver.ai.prefs;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import com.dbtools.dbeaver.ai.json.MiniJson;

/** Дополнительная модель на общем API-подключении. */
public record ModelProfile(String id, String name, String model, int contextTokens) {
    public ModelProfile {
        name = name.strip();
        model = model.strip();
        if (!id.matches("[A-Za-z0-9-]{1,64}") || name.isBlank() || name.length() > 80
                || model.isBlank() || model.length() > 256) {
            throw new IllegalArgumentException("Укажите название профиля и идентификатор модели.");
        }
        contextTokens = AiSettings.normalizeContextTokens(contextTokens);
    }

    static String encode(List<ModelProfile> models) {
        return models.stream().map(profile -> "{\"id\":" + MiniJson.quote(profile.id())
            + ",\"name\":" + MiniJson.quote(profile.name()) + ",\"model\":" + MiniJson.quote(profile.model())
            + ",\"contextTokens\":" + profile.contextTokens() + "}")
            .collect(Collectors.joining(",", "[", "]"));
    }

    static List<ModelProfile> decode(String value) {
        if (value == null || value.isBlank()) {
            return List.of();
        }
        Map<String, ModelProfile> profiles = new LinkedHashMap<>();
        try {
            if (MiniJson.parse(value) instanceof List<?> entries) {
                for (Object entry : entries) {
                    if (entry instanceof Map<?, ?> row && row.get("id") instanceof String id
                            && row.get("name") instanceof String name && row.get("model") instanceof String model) {
                        try {
                            int tokens = row.get("contextTokens") instanceof Number n
                                ? n.intValue() : AiSettings.DEFAULT_CONTEXT_TOKENS;
                            profiles.putIfAbsent(id, new ModelProfile(id, name, model, tokens));
                        } catch (IllegalArgumentException e) {
                            // Повреждённая запись не мешает загрузить остальные модели.
                        }
                    }
                }
            }
        } catch (IllegalArgumentException e) {
            return List.of();
        }
        return List.copyOf(profiles.values());
    }
}
