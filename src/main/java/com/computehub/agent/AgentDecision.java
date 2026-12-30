package com.computehub.agent;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class AgentDecision {
    private String thought;
    private String toolName;
    private Map<String, Object> toolArgs;
    private String finalAnswer;

    public boolean isFinal() {
        return finalAnswer != null && !finalAnswer.isBlank();
    }
}
