package com.computehub.agent;

import com.computehub.config.ComputeHubProperties;
import com.computehub.memory.TieredMemoryService;
import com.computehub.rag.*;
import com.computehub.tools.DynamicToolRouter;
import com.computehub.tools.FinOpsToolRegistry;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class AgentResilienceAndReActTest {

    @Test
    void shouldExecuteReActWithDynamicToolRoutingAndSseEvents() {
        ComputeHubProperties props = new ComputeHubProperties();
        ObjectMapper mapper = new ObjectMapper();
        EmbeddingClient embedding = new DeterministicHybridEmbeddingClient();
        InMemoryHybridPolicyStore store = new InMemoryHybridPolicyStore();
        PolicyIngestionPipeline pipeline = new PolicyIngestionPipeline(new PolicyChunker(), new KeywordEnricher(), embedding, store);
        pipeline.ingestDocuments(FinOpsPolicyCorpusLoader.buildCorpus());

        HybridPolicyRetriever retriever = new HybridPolicyRetriever(embedding, store, new QueryRewriter(), props);
        TieredMemoryService memory = new TieredMemoryService(props);
        FinOpsToolRegistry registry = new FinOpsToolRegistry(retriever, memory, mapper);
        registry.init();
        DynamicToolRouter router = new DynamicToolRouter(registry, embedding, props);
        router.buildIndex();

        ToolResilienceExecutor resilience = new ToolResilienceExecutor(props);
        ReActAgent agent = new ReActAgent(new RuleBasedMockLlmGateway(), resilience, registry, router, mapper);
        AgentOrchestratorService orchestrator = new AgentOrchestratorService(agent, memory, registry, router, props);

        List<String> eventTypes = new ArrayList<>();
        AgentResponse resp = orchestrator.chat("s-1", "t-1",
                "帮我查一下北京区 H20 GPU 的实时空闲余量",
                evt -> eventTypes.add(evt.getType()));

        assertEquals(AgentState.FINISHED, resp.getState());
        assertNotNull(resp.getAnswer());
        assertTrue(resp.getSteps().size() >= 2);
        assertEquals("searchTools", resp.getSteps().get(0).getActionName());
        assertTrue(eventTypes.contains("thought"));
        assertTrue(eventTypes.contains("tool_call"));
        assertTrue(eventTypes.contains("tool_result"));
        assertTrue(eventTypes.contains("answer"));
        assertTrue(eventTypes.contains("done"));
        assertTrue(resp.getToolSchemaTokensUsed() < resp.getFullSchemaTokensBaseline());
    }

    @Test
    void shouldRetryWithExponentialBackoffAndSucceedOnThirdAttempt() {
        List<Long> sleeps = new ArrayList<>();
        AtomicInteger calls = new AtomicInteger(0);
        ToolCircuitBreaker cb = new ToolCircuitBreaker(3, 60_000L);
        ToolResilienceExecutor exec = new ToolResilienceExecutor(2000L, 2, 200L, cb, sleeps::add);

        ToolExecutionResult res = exec.execute("flaky_gpu_api", () -> {
            if (calls.incrementAndGet() < 3) {
                throw new RuntimeException("503 Service Unavailable");
            }
            return "{\"ok\":true}";
        });

        assertTrue(res.isSuccess());
        assertFalse(res.isDegraded());
        assertEquals(3, res.getAttempts());
        assertEquals(List.of(200L, 400L), sleeps);
        assertEquals(ToolCircuitBreaker.State.CLOSED, exec.getCircuitState("flaky_gpu_api"));
    }

    @Test
    void shouldTimeoutThenTripCircuitAndRecoverAfterHalfOpenProbe() {
        AtomicLong fakeNow = new AtomicLong(1_000_000L);
        Clock mutableClock = new Clock() {
            @Override public ZoneId getZone() { return ZoneId.of("UTC"); }
            @Override public Clock withZone(ZoneId zone) { return this; }
            @Override public Instant instant() { return Instant.ofEpochMilli(fakeNow.get()); }
        };

        ToolCircuitBreaker cb = new ToolCircuitBreaker(3, 60_000L, mutableClock);
        ToolResilienceExecutor exec = new ToolResilienceExecutor(80L, 1, 10L, cb, ms -> {});

        // 连续 3 次超时触发熔断 OPEN
        for (int i = 0; i < 3; i++) {
            ToolExecutionResult r = exec.execute("slow_api", () -> {
                try { Thread.sleep(300L); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                return "late";
            });
            assertTrue(r.isDegraded());
        }
        assertEquals(ToolCircuitBreaker.State.OPEN, exec.getCircuitState("slow_api"));

        // 熔断打开期间快速失败降级（attempts == 0）
        ToolExecutionResult fastFail = exec.execute("slow_api", () -> "should-not-run");
        assertTrue(fastFail.isDegraded());
        assertEquals("CIRCUIT_OPEN", fastFail.getErrorReason());
        assertEquals(0, fastFail.getAttempts());

        // 推进 60s 后进入 HALF_OPEN 探活并恢复 CLOSED
        fakeNow.addAndGet(60_001L);
        ToolExecutionResult recovered = exec.execute("slow_api", () -> "{\"recovered\":true}");
        assertTrue(recovered.isSuccess());
        assertEquals(ToolCircuitBreaker.State.CLOSED, exec.getCircuitState("slow_api"));
    }

    @Test
    void shouldDegradeGracefullyOnEmptyToolNameAndDuplicateCall() {
        ComputeHubProperties props = new ComputeHubProperties();
        ObjectMapper mapper = new ObjectMapper();
        EmbeddingClient embedding = new DeterministicHybridEmbeddingClient();
        InMemoryHybridPolicyStore store = new InMemoryHybridPolicyStore();
        HybridPolicyRetriever retriever = new HybridPolicyRetriever(embedding, store, new QueryRewriter(), props);
        TieredMemoryService memory = new TieredMemoryService(props);
        FinOpsToolRegistry registry = new FinOpsToolRegistry(retriever, memory, mapper);
        registry.init();
        DynamicToolRouter router = new DynamicToolRouter(registry, embedding, props);
        router.buildIndex();
        ToolResilienceExecutor resilience = new ToolResilienceExecutor(props);

        // Case 1: 缺少 toolName 且无 finalAnswer 时优雅降级为 DEGRADED，不触发 Map.of NPE/FAILED
        LlmGateway emptyToolLlm = ctx -> AgentDecision.builder().thought("格式异常测试").build();
        ReActAgent emptyToolAgent = new ReActAgent(emptyToolLlm, resilience, registry, router, mapper);
        AgentOrchestratorService emptyToolOrchestrator = new AgentOrchestratorService(emptyToolAgent, memory, registry, router, props);
        List<String> emptyEvents = new ArrayList<>();
        AgentResponse emptyResp = emptyToolOrchestrator.chat("s-empty", "t-1", "测试空工具名", evt -> emptyEvents.add(evt.getType()));

        assertEquals(AgentState.DEGRADED, emptyResp.getState());
        assertTrue(emptyResp.getDegradedTools().contains("llm_decision"));
        assertTrue(emptyEvents.contains("degraded"));

        // Case 2: 重复调用相同工具与参数时触发防死循环，状态标记为 DEGRADED
        LlmGateway duplicateCallLlm = ctx -> AgentDecision.builder()
                .thought("重复查询账单")
                .toolName("query_tenant_bill_summary")
                .toolArgs(java.util.Map.of("tenantId", "t-1"))
                .build();
        ReActAgent dupAgent = new ReActAgent(duplicateCallLlm, resilience, registry, router, mapper);
        AgentOrchestratorService dupOrchestrator = new AgentOrchestratorService(dupAgent, memory, registry, router, props);
        List<String> dupEvents = new ArrayList<>();
        AgentResponse dupResp = dupOrchestrator.chat("s-dup", "t-1", "测试重复调用", evt -> dupEvents.add(evt.getType()));

        assertEquals(AgentState.DEGRADED, dupResp.getState());
        assertTrue(dupResp.getDegradedTools().contains("query_tenant_bill_summary"));
        assertTrue(dupResp.getAnswer().contains("防死循环"));
        assertTrue(dupEvents.contains("degraded"));
    }
}
