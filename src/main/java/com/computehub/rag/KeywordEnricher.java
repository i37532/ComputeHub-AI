package com.computehub.rag;

import org.springframework.stereotype.Component;

import java.util.*;

/**
 * 关键词增强器：提取云算力、GPU 型号、模型名、计费模式、SLA 与 Region 领域实体词，提升混合检索精确召回率。
 */
@Component
public class KeywordEnricher {

    private static final List<String> DOMAIN_TERMS = List.of(
            "h20", "a100", "h100", "h800", "l40s", "a10", "v100", "4090", "910b",
            "deepseek-v3", "deepseek-r1", "qwen-max", "qwen-plus", "glm-4", "glm-5", "embedding-v3",
            "cn-beijing", "cn-shanghai", "cn-hangzhou", "cn-shenzhen", "us-west", "ap-southeast",
            "spot", "抢占式", "预留实例", "包年包月", "按量付费", "ri", "saving-plan", "节省计划",
            "sla", "退订", "退款", "违约金", "限流", "tpm", "rpm", "qps", "batch", "批量推理",
            "缓存命中", "prompt-cache", "上下文缓存", "发票", "对账", "账单", "超额", "配额", "秒杀",
            "一人一单", "转让", "代金券", "叠券", "vpc", "rdma", "infiniband", "kv-cache", "nvlink",
            "合规", "等保", "日志留存", "数据不出境", "异地灾备", "赔付", "工单", "升级"
    );

    public List<String> enrich(PolicyChunk chunk) {
        String combined = (chunk.getTitle() + " " + chunk.getContent()).toLowerCase(Locale.ROOT);
        LinkedHashSet<String> keywords = new LinkedHashSet<>();
        if (chunk.getRegion() != null && !"GLOBAL".equalsIgnoreCase(chunk.getRegion())) {
            keywords.add(chunk.getRegion().toLowerCase(Locale.ROOT));
        }
        if (chunk.getCategory() != null) {
            keywords.add(chunk.getCategory().toLowerCase(Locale.ROOT));
        }
        for (String term : DOMAIN_TERMS) {
            if (combined.contains(term)) {
                keywords.add(term);
            }
        }
        return new ArrayList<>(keywords);
    }
}
