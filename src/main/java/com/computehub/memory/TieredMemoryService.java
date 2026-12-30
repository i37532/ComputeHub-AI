package com.computehub.memory;

import com.computehub.config.ComputeHubProperties;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

/**
 * 分层记忆架构：
 * - L1 即时滑动窗口（保留最近 windowSize 条消息）
 * - L2 会话滚动摘要（消息数或 Token 超阈值时后台异步触发压缩，不阻塞对话主链路）
 * - L3 用户长期偏好（跨会话提取并持久化常用 Region / GPU 卡型 / 模型 / 成本优先级）
 */
@Slf4j
@Service
public class TieredMemoryService {

    private final int windowSize;
    private final int compressThreshold;
    private final int compressTokenThreshold;

    private final ConcurrentHashMap<String, List<MemoryMessage>> l1Windows = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, SessionSummary> l2Summaries = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, ConcurrentHashMap<String, String>> l3Preferences = new ConcurrentHashMap<>();
    private final ExecutorService asyncCompressor;
    private final AtomicInteger asyncCompressCount = new AtomicInteger(0);

    public TieredMemoryService(ComputeHubProperties props) {
        this.windowSize = props.getMemory().getWindowSize();
        this.compressThreshold = props.getMemory().getCompressThreshold();
        this.compressTokenThreshold = props.getMemory().getCompressTokenThreshold();
        this.asyncCompressor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "memory-async-compressor");
            t.setDaemon(true);
            return t;
        });
    }

    public void recordMessage(String sessionId, String tenantId, String role, String content) {
        if (content == null || content.isBlank()) return;
        List<MemoryMessage> window = l1Windows.computeIfAbsent(sessionId,
                k -> Collections.synchronizedList(new ArrayList<>()));
        window.add(new MemoryMessage(role, content, System.currentTimeMillis()));

        if ("user".equalsIgnoreCase(role)) {
            extractLongTermPreferences(tenantId, content);
        }

        if (shouldCompress(window)) {
            CompletableFuture.runAsync(() -> compressSession(sessionId, tenantId), asyncCompressor);
        }
    }

    public String buildContextPrompt(String sessionId, String tenantId) {
        StringBuilder sb = new StringBuilder();
        Map<String, String> prefs = getLongTermPreferences(tenantId);
        if (!prefs.isEmpty()) {
            sb.append("【长期偏好】").append(prefs).append("\n");
        }
        SessionSummary summary = l2Summaries.get(sessionId);
        if (summary != null && !summary.getSummaryText().isBlank()) {
            sb.append("【历史摘要(").append(summary.getCompressedTurns()).append("条)】")
                    .append(summary.getSummaryText()).append("\n");
        }
        List<MemoryMessage> window = getRecentWindow(sessionId);
        if (!window.isEmpty()) {
            sb.append("【近期对话】\n");
            for (MemoryMessage m : window) {
                sb.append(m.getRole()).append(": ").append(m.getContent()).append("\n");
            }
        }
        return sb.toString().trim();
    }

    public List<MemoryMessage> getRecentWindow(String sessionId) {
        List<MemoryMessage> window = l1Windows.get(sessionId);
        if (window == null) return List.of();
        synchronized (window) {
            int from = Math.max(0, window.size() - windowSize);
            return new ArrayList<>(window.subList(from, window.size()));
        }
    }

    public int getWindowSize(String sessionId) {
        List<MemoryMessage> window = l1Windows.get(sessionId);
        return window == null ? 0 : window.size();
    }

    public SessionSummary getSummary(String sessionId) {
        return l2Summaries.get(sessionId);
    }

    public Map<String, String> getLongTermPreferences(String tenantId) {
        ConcurrentHashMap<String, String> prefs = l3Preferences.get(tenantId);
        return prefs == null ? Map.of() : new LinkedHashMap<>(prefs);
    }

    public int getAsyncCompressCount() {
        return asyncCompressCount.get();
    }

    public void flushAsyncCompressor() throws Exception {
        asyncCompressor.submit(() -> null).get(5, TimeUnit.SECONDS);
    }

    private boolean shouldCompress(List<MemoryMessage> window) {
        synchronized (window) {
            if (window.size() > compressThreshold) {
                return true;
            }
            int estTokens = window.stream().mapToInt(m -> estimateTokens(m.getContent())).sum();
            return estTokens > compressTokenThreshold && window.size() > windowSize;
        }
    }

    void compressSession(String sessionId, String tenantId) {
        List<MemoryMessage> window = l1Windows.get(sessionId);
        if (window == null) return;
        List<MemoryMessage> toEvict;
        synchronized (window) {
            if (window.size() <= windowSize) {
                return;
            }
            int evictCount = window.size() - windowSize;
            toEvict = new ArrayList<>(window.subList(0, evictCount));
            window.subList(0, evictCount).clear();
        }

        String digest = toEvict.stream()
                .map(m -> m.getRole() + ":" + shorten(m.getContent(), 60))
                .collect(Collectors.joining("；"));

        l2Summaries.compute(sessionId, (k, existing) -> {
            if (existing == null) {
                return new SessionSummary(sessionId, tenantId, digest, toEvict.size(), System.currentTimeMillis());
            }
            String merged = shorten(existing.getSummaryText() + " | " + digest, 420);
            return new SessionSummary(sessionId, tenantId, merged,
                    existing.getCompressedTurns() + toEvict.size(), System.currentTimeMillis());
        });
        asyncCompressCount.incrementAndGet();
        log.debug("Compressed {} messages into L2 summary for session={}", toEvict.size(), sessionId);
    }

    private void extractLongTermPreferences(String tenantId, String text) {
        if (tenantId == null || tenantId.isBlank()) return;
        String lower = text.toLowerCase(Locale.ROOT);
        ConcurrentHashMap<String, String> prefs = l3Preferences.computeIfAbsent(tenantId, k -> new ConcurrentHashMap<>());

        if (lower.contains("北京") || lower.contains("cn-beijing")) prefs.put("preferred_region", "cn-beijing");
        else if (lower.contains("上海") || lower.contains("cn-shanghai")) prefs.put("preferred_region", "cn-shanghai");
        else if (lower.contains("美西") || lower.contains("us-west")) prefs.put("preferred_region", "us-west");

        if (lower.contains("h20")) prefs.put("preferred_gpu", "H20");
        else if (lower.contains("a100")) prefs.put("preferred_gpu", "A100");
        else if (lower.contains("l40s")) prefs.put("preferred_gpu", "L40S");
        else if (lower.contains("h800")) prefs.put("preferred_gpu", "H800");

        if (lower.contains("deepseek-v3") || lower.contains("满血v3")) prefs.put("preferred_model", "DeepSeek-V3");
        else if (lower.contains("deepseek-r1") || lower.contains("r1")) prefs.put("preferred_model", "DeepSeek-R1");
        else if (lower.contains("qwen-max")) prefs.put("preferred_model", "Qwen-Max");

        if (lower.contains("省钱") || lower.contains("便宜") || lower.contains("成本优先") || lower.contains("最低价")) {
            prefs.put("cost_priority", "COST_FIRST");
        } else if (lower.contains("低延迟") || lower.contains("稳定优先") || lower.contains("sla优先")) {
            prefs.put("cost_priority", "LATENCY_SLA_FIRST");
        }
    }

    private int estimateTokens(String text) {
        return Math.max(1, (int) Math.ceil(text.length() / 1.8));
    }

    private String shorten(String s, int maxLen) {
        if (s.length() <= maxLen) return s;
        return s.substring(0, maxLen) + "...";
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class MemoryMessage {
        private String role;
        private String content;
        private long timestampMs;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class SessionSummary {
        private String sessionId;
        private String tenantId;
        private String summaryText;
        private int compressedTurns;
        private long updatedAtMs;
    }
}
