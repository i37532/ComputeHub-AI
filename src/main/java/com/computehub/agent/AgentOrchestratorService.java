package com.computehub.agent;

import com.computehub.config.ComputeHubProperties;
import com.computehub.memory.TieredMemoryService;
import com.computehub.tools.DynamicToolRouter;
import com.computehub.tools.FinOpsTool;
import com.computehub.tools.FinOpsToolRegistry;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;

@Service
@RequiredArgsConstructor
public class AgentOrchestratorService {

    private final ReActAgent reActAgent;
    private final TieredMemoryService memoryService;
    private final FinOpsToolRegistry toolRegistry;
    private final DynamicToolRouter toolRouter;
    private final ComputeHubProperties properties;

    public AgentResponse chat(String sessionId, String tenantId, String userQuery, Consumer<AgentSseEvent> eventSink) {
        String sid = (sessionId == null || sessionId.isBlank()) ? "default-session" : sessionId;
        String tid = (tenantId == null || tenantId.isBlank()) ? "tenant-demo" : tenantId;

        // 1. 写入用户消息并提取长期偏好，超阈值时异步触发摘要压缩
        memoryService.recordMessage(sid, tid, "user", userQuery);
        String memoryPrompt = memoryService.buildContextPrompt(sid, tid);

        // 2. 初始化常驻核心工具集（两级按需加载第一级）
        Map<String, FinOpsTool> coreTools = new LinkedHashMap<>();
        for (FinOpsTool t : toolRegistry.getCoreTools()) {
            coreTools.put(t.getName(), t);
        }

        AgentContext context = AgentContext.builder()
                .sessionId(sid)
                .tenantId(tid)
                .userQuery(userQuery)
                .memoryPrompt(memoryPrompt)
                .maxSteps(properties.getAgent().getMaxSteps())
                .activeTools(coreTools)
                .eventSink(eventSink)
                .build();

        // 3. 运行 ReActAgent 状态机
        AgentResponse response = reActAgent.run(context);
        response.setFullSchemaTokensBaseline(toolRouter.estimateSchemaTokens(toolRegistry.getAllTools()));

        // 4. 写回助手回复至分层记忆
        memoryService.recordMessage(sid, tid, "assistant", response.getAnswer());
        return response;
    }
}
