package com.computehub.rag;

import lombok.AllArgsConstructor;
import lombok.Data;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 查询重写与元数据过滤器解析器：
 * 1) 将口语化别名/缩写展开为标准云算力/FinOps 领域术语
 * 2) 从查询与用户长期偏好中推断 Region、Category，默认强制过滤 status=ACTIVE，剔除已下线旧政策干扰
 */
@Component
public class QueryRewriter {

    private static final Map<String, String> SYNONYM_EXPANSION = new LinkedHashMap<>();

    static {
        SYNONYM_EXPANSION.put("北京区", "cn-beijing 北京 华北");
        SYNONYM_EXPANSION.put("北京", "cn-beijing 北京 华北");
        SYNONYM_EXPANSION.put("上海区", "cn-shanghai 上海 华东");
        SYNONYM_EXPANSION.put("上海", "cn-shanghai 上海 华东");
        SYNONYM_EXPANSION.put("杭州区", "cn-hangzhou 杭州");
        SYNONYM_EXPANSION.put("美西", "us-west 美国西部 硅谷");
        SYNONYM_EXPANSION.put("新加坡", "ap-southeast 东南亚 新加坡");
        SYNONYM_EXPANSION.put("抢占卡", "spot 抢占式 中断 回收 竞价");
        SYNONYM_EXPANSION.put("竞价卡", "spot 抢占式 竞价 回收");
        SYNONYM_EXPANSION.put("包年", "包年包月 预留实例 ri 折扣 退订");
        SYNONYM_EXPANSION.put("省钱计划", "saving-plan 节省计划 承诺消费 折扣");
        SYNONYM_EXPANSION.put("退款", "退订 退款 违约金 手续费");
        SYNONYM_EXPANSION.put("退钱", "退订 退款 违约金 手续费");
        SYNONYM_EXPANSION.put("限速", "限流 tpm rpm qps 429");
        SYNONYM_EXPANSION.put("爆并发", "限流 tpm rpm qps 429 扩容");
        SYNONYM_EXPANSION.put("满血v3", "deepseek-v3 满血版 token 定价");
        SYNONYM_EXPANSION.put("r1", "deepseek-r1 推理模型 思维链 定价");
        SYNONYM_EXPANSION.put("缓存打折", "prompt-cache 上下文缓存 命中 计费");
        SYNONYM_EXPANSION.put("掉线赔", "sla 赔偿 赔付 故障 可用性");
        SYNONYM_EXPANSION.put("挂了赔", "sla 赔偿 赔付 故障 可用性");
        SYNONYM_EXPANSION.put("抢包", "秒杀 算力包 一人一单 限领 转让");
        SYNONYM_EXPANSION.put("开票", "发票 增值税 对账 账单");
        SYNONYM_EXPANSION.put("出境", "数据不出境 合规 等保 留存");
        SYNONYM_EXPANSION.put("批量打折", "batch 批量推理 离线 折扣");
    }

    public RewrittenQuery rewrite(String rawQuery, Map<String, String> userPrefs) {
        String q = rawQuery == null ? "" : rawQuery.trim();
        String lower = q.toLowerCase();
        StringBuilder expanded = new StringBuilder(q);

        for (Map.Entry<String, String> e : SYNONYM_EXPANSION.entrySet()) {
            if (lower.contains(e.getKey())) {
                expanded.append(' ').append(e.getValue());
            }
        }

        String region = inferRegion(lower);
        if (region == null && userPrefs != null && userPrefs.containsKey("preferred_region")) {
            region = userPrefs.get("preferred_region");
        }

        String category = inferCategory(lower);
        MetadataFilter filter = MetadataFilter.builder()
                .status("ACTIVE")
                .region(region)
                .category(category)
                .build();
        return new RewrittenQuery(q, expanded.toString(), filter);
    }

    private String inferRegion(String lower) {
        if (lower.contains("北京") || lower.contains("cn-beijing") || lower.contains("华北")) return "cn-beijing";
        if (lower.contains("上海") || lower.contains("cn-shanghai") || lower.contains("华东")) return "cn-shanghai";
        if (lower.contains("美西") || lower.contains("us-west") || lower.contains("硅谷")) return "us-west";
        if (lower.contains("新加坡") || lower.contains("ap-southeast")) return "ap-southeast";
        return null;
    }

    private String inferCategory(String lower) {
        if (lower.contains("退订") || lower.contains("退款") || lower.contains("退钱") || lower.contains("违约金")) {
            return "REFUND";
        }
        if (lower.contains("sla") || lower.contains("赔") || lower.contains("可用性") || lower.contains("故障补偿")) {
            return "SLA";
        }
        if (lower.contains("合规") || lower.contains("等保") || lower.contains("不出境") || lower.contains("日志留存")
                || lower.contains("pii") || lower.contains("脱敏")) {
            return "COMPLIANCE";
        }
        if (lower.contains("秒杀") || lower.contains("抢包") || lower.contains("一人一单") || lower.contains("叠券")
                || lower.contains("代金券") || lower.contains("转让") || lower.contains("限领")) {
            return "QUOTA_FLASH";
        }
        if (lower.contains("token") || lower.contains("限流") || lower.contains("tpm") || lower.contains("rpm")
                || lower.contains("deepseek") || lower.contains("qwen") || lower.contains("glm")
                || lower.contains("batch") || lower.contains("批量推理") || lower.contains("缓存命中")
                || lower.contains("prompt-cache") || lower.contains("embedding") || lower.contains("限速")
                || lower.contains("429") || lower.contains("r1") || lower.contains("v3")) {
            return "TOKEN_API";
        }
        return null;
    }

    @Data
    @AllArgsConstructor
    public static class RewrittenQuery {
        private String originalQuery;
        private String rewrittenText;
        private MetadataFilter filter;
    }
}
