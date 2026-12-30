package com.computehub.rag;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * 文档解析切分 -> 关键词增强 -> 向量化 -> PGVector 入库管线
 */
@Service
@RequiredArgsConstructor
public class PolicyIngestionPipeline {

    private final PolicyChunker chunker;
    private final KeywordEnricher keywordEnricher;
    private final EmbeddingClient embeddingClient;
    private final PolicyVectorStore vectorStore;

    public int ingestDocuments(List<PolicyDocument> docs) {
        List<PolicyChunk> allChunks = new ArrayList<>();
        for (PolicyDocument doc : docs) {
            List<PolicyChunk> chunks = chunker.chunk(doc);
            for (PolicyChunk chunk : chunks) {
                chunk.setKeywords(keywordEnricher.enrich(chunk));
                chunk.setEmbedding(embeddingClient.embed(chunk.searchableText()));
                allChunks.add(chunk);
            }
        }
        vectorStore.upsertAll(allChunks);
        return allChunks.size();
    }
}
