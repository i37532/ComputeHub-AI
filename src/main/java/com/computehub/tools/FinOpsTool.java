package com.computehub.tools;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Map;
import java.util.function.Function;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FinOpsTool {
    private String name;
    private String category;
    private boolean core;
    private String description;
    private String keywords;
    private String parametersJsonSchema;
    private Function<Map<String, Object>, String> executor;

    public String execute(Map<String, Object> args) {
        return executor.apply(args == null ? Map.of() : args);
    }

    public String searchableText() {
        return name.replace('_', ' ') + " " + category + " " + description + " " + keywords;
    }

    public String compactSchemaPrompt() {
        return "{\"name\":\"" + name + "\",\"description\":\"" + description
                + "\",\"parameters\":" + parametersJsonSchema + "}";
    }
}
