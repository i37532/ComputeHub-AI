package com.computehub.agent;

import com.computehub.tools.DynamicToolRouter;
import com.computehub.tools.FinOpsTool;
import com.computehub.tools.FinOpsToolRegistry;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * ReAct 分层推理智能体：Thought -> Action(searchTools / Tool) -> Observation -> Answer
 * 与 ToolResilienceExecutor（超时/重试/熔断）和 DynamicToolRouter（两级按需加载工具）联动。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ReActAgent extends BaseAgent {

    private final LlmGateway llmGateway;
    private final ToolResilienceExecutor resilienceExecutor;
    private final FinOpsToolRegistry toolRegistry;
    private final DynamicToolRouter toolRouter;
    private final ObjectMapper objectMapper;

    @Override
    protected boolean step(AgentContext context) {
        // 统计本轮注入 Tool Schema 消耗的 Token
        int schemaTokens = toolRouter.estimateSchemaTokens(context.getActiveTools().values());
        context.setToolSchemaTokensUsed(Math.max(context.getToolSchemaTokensUsed(), schemaTokens));

        AgentDecision decision = llmGateway.decide(context);
        String thought = decision.getThought() == null ? "" : decision.getThought();
        context.emit("thought", thought, Map.of("schemaTokens", schemaTokens));

        if (decision.isFinal()) {
            context.setFinalAnswer(decision.getFinalAnswer());
            return true;
        }

        String toolName = decision.getToolName();
        if (toolName == null || toolName.isBlank()) {
            String fallback = !thought.isBlank() ? thought : "模型本轮未返回有效工具名或最终回答，已自动降级收口。";
            context.getDegradedTools().add("llm_decision");
            context.setState(AgentState.DEGRADED);
            context.setFinalAnswer(fallback);
            context.emit("degraded", "决策格式异常降级：缺少 toolName/finalAnswer", Map.of("reason", "EMPTY_TOOL_NAME"));
            return true;
        }
        Map<String, Object> args = decision.getToolArgs() == null ? Map.of() : decision.getToolArgs();
        String sig = toolName + ":" + args;
        if (!context.getCallSignatures().add(sig)) {
            context.getDegradedTools().add(toolName);
            context.setState(AgentState.DEGRADED);
            context.setFinalAnswer("检测到重复工具调用（" + toolName + "），已自动触发防死循环终止并返回当前结果。");
            context.emit("degraded", context.getFinalAnswer(), Map.of("tool", toolName));
            return true;
        }

        context.emit("tool_call", "调用工具 " + toolName, Map.of("tool", toolName, "args", args));

        ToolExecutionResult execResult;
        if ("searchTools".equals(toolName)) {
            execResult = handleSearchTools(context, args);
        } else {
            FinOpsTool tool = context.getActiveTools().get(toolName);
            if (tool == null) {
                tool = toolRegistry.findByName(toolName).orElse(null);
            }
            if (tool == null) {
                execResult = ToolExecutionResult.degraded(toolName, "TOOL_NOT_FOUND", 0, 0);
            } else {
                FinOpsTool finalTool = tool;
                execResult = resilienceExecutor.execute(toolName, () -> finalTool.execute(args));
            }
        }

        if (execResult.isDegraded()) {
            context.getDegradedTools().add(toolName);
            context.setState(AgentState.DEGRADED);
            context.emit("degraded", "工具降级：" + toolName + " (" + execResult.getErrorReason() + ")",
                    Map.of("tool", toolName, "attempts", execResult.getAttempts()));
        } else {
            context.emit("tool_result", "工具返回 " + toolName,
                    Map.of("tool", toolName, "latencyMs", execResult.getLatencyMs(), "attempts", execResult.getAttempts()));
        }

        context.getSteps().add(AgentStep.builder()
                .index(context.getCurrentStep())
                .thought(decision.getThought())
                .actionName(toolName)
                .actionArgs(args)
                .observation(execResult.getContent())
                .degraded(execResult.isDegraded())
                .latencyMs(execResult.getLatencyMs())
                .build());
        return false;
    }

    private ToolExecutionResult handleSearchTools(AgentContext context, Map<String, Object> args) {
        long start = System.currentTimeMillis();
        String query = String.valueOf(args.getOrDefault("query", context.getUserQuery()));
        int topK = 4;
        if (args.get("topK") instanceof Number n) {
            topK = n.intValue();
        }
        List<FinOpsTool> recalled = toolRouter.searchTools(query, topK);
        for (FinOpsTool t : recalled) {
            context.getActiveTools().put(t.getName(), t);
        }
        try {
            List<Map<String, String>> summary = recalled.stream()
                    .map(t -> Map.of("name", t.getName(), "category", t.getCategory(), "description", t.getDescription()))
                    .toList();
            String json = objectMapper.writeValueAsString(Map.of(
                    "recalledCount", recalled.size(),
                    "mountedTools", summary
            ));
            return ToolExecutionResult.ok("searchTools", json, 1, System.currentTimeMillis() - start);
        } catch (Exception e) {
            return ToolExecutionResult.degraded("searchTools", e.getMessage(), 1, System.currentTimeMillis() - start);
        }
    }
}
