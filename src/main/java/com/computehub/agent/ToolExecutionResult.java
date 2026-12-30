package com.computehub.agent;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ToolExecutionResult {
    private boolean success;
    private boolean degraded;
    private String toolName;
    private String content;
    private String errorReason;
    private int attempts;
    private long latencyMs;

    public static ToolExecutionResult ok(String toolName, String content, int attempts, long latencyMs) {
        return ToolExecutionResult.builder()
                .success(true)
                .degraded(false)
                .toolName(toolName)
                .content(content)
                .attempts(attempts)
                .latencyMs(latencyMs)
                .build();
    }

    public static ToolExecutionResult degraded(String toolName, String errorReason, int attempts, long latencyMs) {
        return ToolExecutionResult.builder()
                .success(false)
                .degraded(true)
                .toolName(toolName)
                .errorReason(errorReason)
                .content("{\"degraded\":true,\"tool\":\"" + toolName + "\",\"reason\":\""
                        + sanitize(errorReason) + "\",\"hint\":\"依赖服务暂时抖动或处于熔断保护中，请基于已有数据或规则说明平滑回复用户\"}")
                .attempts(attempts)
                .latencyMs(latencyMs)
                .build();
    }

    private static String sanitize(String s) {
        if (s == null) {
            return "unknown";
        }
        return s.replace("\"", "'").replace("\n", " ").replace("\r", " ");
    }
}
