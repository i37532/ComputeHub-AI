package com.computehub.rag;

import com.computehub.config.ComputeHubProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * 混合检索引擎：
 * - 生产链路 retrieve(): Query Rewrite + 业务状态/区域/分类元数据过滤 + PGVector/余弦向量 & BM25/全文双路召回 + RRF 融合
 * - 对照链路 naiveVectorSearch(): 无重写、无元数据过滤、纯向量召回（用于离线 A/B Benchmark）
 */
@Service
@RequiredArgsConstructor
public class HybridPolicyRetriever {

    private final EmbeddingClient embeddingClient;
    private final PolicyVectorStore vectorStore;
    private final QueryRewriter queryRewriter;
    private final ComputeHubProperties properties;

    public List<RetrievedChunk> naiveVectorSearch(String rawQuery, int topK) {
        float[] vec = embeddingClient.embed(rawQuery);
        return vectorStore.vectorSearch(vec, null, topK);
    }

    public List<RetrievedChunk> retrieve(String rawQuery, Map<String, String> userPrefs, int topK) {
        QueryRewriter.RewrittenQuery rw = queryRewriter.rewrite(rawQuery, userPrefs);
        List<RetrievedChunk> result = hybridSearchWithFilter(rw.getRewrittenText(), rw.getFilter(), topK);
        // 若叠加 category 过滤过于严格导致空结果，则平滑放宽 category（保留 ACTIVE + region 过滤）
        if (result.isEmpty() && rw.getFilter().getCategory() != null) {
            MetadataFilter relaxed = MetadataFilter.builder()
                    .status(rw.getFilter().getStatus())
                    .region(rw.getFilter().getRegion())
                    .build();
            result = hybridSearchWithFilter(rw.getRewrittenText(), relaxed, topK);
        }
        return result;
    }

    private List<RetrievedChunk> hybridSearchWithFilter(String text, MetadataFilter filter, int topK) {
        int candidateK = Math.max(topK * 4, 20);
        int rrfK = properties.getRag().getRrfK();
        float[] qVec = embeddingClient.embed(text);

        List<RetrievedChunk> vecHits = vectorStore.vectorSearch(qVec, filter, candidateK);
        List<RetrievedChunk> kwHits = vectorStore.keywordSearch(text, filter, candidateK);

        Map<String, RetrievedChunk> merged = new LinkedHashMap<>();
        Map<String, Double> scores = new HashMap<>();

        for (int i = 0; i < vecHits.size(); i++) {
            RetrievedChunk rc = vecHits.get(i);
            String id = rc.getChunk().getId();
            merged.putIfAbsent(id, RetrievedChunk.builder().chunk(rc.getChunk()).build());
            merged.get(id).setVectorScore(rc.getVectorScore());
            scores.merge(id, 1.0 / (rrfK + i + 1), Double::sum);
        }

        for (int i = 0; i < kwHits.size(); i++) {
            RetrievedChunk rc = kwHits.get(i);
            String id = rc.getChunk().getId();
            merged.putIfAbsent(id, RetrievedChunk.builder().chunk(rc.getChunk()).build());
            merged.get(id).setBm25Score(rc.getBm25Score());
            scores.merge(id, 1.35 / (rrfK + i + 1), Double::sum);
        }

        List<RetrievedChunk> ranked = new ArrayList<>();
        for (Map.Entry<String, RetrievedChunk> e : merged.entrySet()) {
            RetrievedChunk item = e.getValue();
            double base = scores.getOrDefault(e.getKey(), 0.0);
            // 若命中明确指定 Region（非 GLOBAL 兜底），小幅加权优先返回区域专属政策
            if (filter != null && filter.getRegion() != null
                    && filter.getRegion().equalsIgnoreCase(item.getChunk().getRegion())) {
                base += 0.008;
            }
            item.setScore(base);
            ranked.add(item);
        }
        ranked.sort(Comparator.comparingDouble(RetrievedChunk::getScore).reversed());
        return ranked.size() > topK ? ranked.subList(0, topK) : ranked;
    }
}
