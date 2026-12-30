package com.computehub.agent;

import com.computehub.tools.FinOpsTool;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.stream.Collectors;

/**
 * 生产/real 模式：基于 Spring AI ChatClient 调用 OpenAI 兼容模型（DeepSeek / GLM / Qwen 等）
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "computehub.infra.mode", havingValue = "real")
public class SpringAiLlmGateway implements LlmGateway {

    private final ChatClient chatClient;
    private final ObjectMapper objectMapper;

    public SpringAiLlmGateway(ChatModel chatModel, ObjectMapper objectMapper) {
        this.chatClient = ChatClient.builder(chatModel).build();
        this.objectMapper = objectMapper;
    }

    @Override
    public AgentDecision decide(AgentContext context) {
        boolean hasSearchedTools = context.getSteps().stream()
                .anyMatch(s -> "searchTools".equals(s.getActionName()));
        String toolSchemas = context.getActiveTools().values().stream()
                .sorted(hasSearchedTools
                        ? Comparator.comparing(FinOpsTool::isCore)
                        : Comparator.comparingInt(t -> 0))
                .map(FinOpsTool::compactSchemaPrompt)
                .collect(Collectors.joining("\n"));
        String history = context.getSteps().stream()
                .map(s -> "Step " + s.getIndex()
                        + " | Thought: " + s.getThought()
                        + " | Action: " + s.getActionName() + "(" + s.getActionArgs() + ")"
                        + " | Observation: " + s.getObservation())
                .collect(Collectors.joining("\n"));

        String systemPrompt = """
                你是 ComputeHub 云算力配额调度与 FinOps 智能体。
                请严格输出单个 JSON 对象（不要输出 Markdown 代码块或额外解释）：
                - 若需要继续调用工具：{"thought":"...","toolName":"...","toolArgs":{...}}
                - 若可以给出最终答复：{"thought":"...","finalAnswer":"..."}
                规则：
                1. 当前仅可见下方已挂载工具；若缺少对应工具，必须先调用 searchTools 元工具按需拉取。
                2. 禁止使用相同参数重复调用已经在【历史推理轨迹】中执行过的工具。
                3. 若【历史推理轨迹】中的 Observation 已包含回答用户问题所需的信息（或工具已降级），必须立即基于已有 Observation 总结输出 {"thought":"...","finalAnswer":"..."}，不要再调用工具。
                4. 每次仅调用一个工具，严格使用字段 toolName 和 toolArgs（不要输出 tool_calls 数组）；若工具需要 tenantId 参数，直接使用【当前会话上下文】中的 tenantId，无需向用户重复追问。
                """;

        String sessionCtx = "sessionId=" + context.getSessionId()
                + ", tenantId=" + context.getTenantId()
                + (hasSearchedTools ? "（提示：已调用过 searchTools，所需业务扩展工具已挂载至下方列表顶部，请优先直接调用业务工具，不要重复调用 searchTools）" : "");

        String userPrompt = "【当前会话上下文】\n" + sessionCtx
                + "\n\n【分层记忆】\n" + (context.getMemoryPrompt() == null ? "无" : context.getMemoryPrompt())
                + "\n\n【已挂载工具 Schema】\n" + toolSchemas
                + "\n\n【历史推理轨迹】\n" + (history.isEmpty() ? "暂无" : history)
                + "\n\n【用户问题】\n" + context.getUserQuery();

        String raw = chatClient.prompt()
                .system(systemPrompt)
                .user(userPrompt)
                .call()
                .content();
        try {
            String cleaned = stripFence(raw);
            AgentDecision parsed = objectMapper.readValue(cleaned, AgentDecision.class);
            if (!parsed.isFinal() && (parsed.getToolName() == null || parsed.getToolName().isBlank())) {
                log.warn("Parsed Spring AI decision missing toolName/finalAnswer, falling back to direct answer: {}", raw);
                String fallbackAnswer = (parsed.getThought() != null && !parsed.getThought().isBlank())
                        ? parsed.getThought()
                        : raw;
                return AgentDecision.builder()
                        .thought("决策缺少 toolName/finalAnswer，降级为直接输出")
                        .finalAnswer(fallbackAnswer)
                        .build();
            }
            return parsed;
        } catch (Exception e) {
            log.warn("Failed to parse Spring AI decision JSON, falling back to direct answer: {}", raw);
            return AgentDecision.builder()
                    .thought("JSON 解析降级为直接输出")
                    .finalAnswer(raw)
                    .build();
        }
    }

    private String stripFence(String text) {
        if (text == null) {
            return "{}";
        }
        String t = text.trim();
        if (t.startsWith("```")) {
            int firstNewline = t.indexOf('\n');
            if (firstNewline > 0) {
                t = t.substring(firstNewline + 1);
            }
            if (t.endsWith("```")) {
                t = t.substring(0, t.length() - 3);
            }
            t = t.trim();
        }
        if (!t.startsWith("{") || !t.endsWith("}")) {
            int firstBrace = t.indexOf('{');
            int lastBrace = t.lastIndexOf('}');
            if (firstBrace >= 0 && lastBrace > firstBrace) {
                t = t.substring(firstBrace, lastBrace + 1);
            }
        }
        return t.trim();
    }
}
