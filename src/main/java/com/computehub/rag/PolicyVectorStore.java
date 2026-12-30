package com.computehub.rag;

import java.util.List;

public interface PolicyVectorStore {
    void upsertAll(List<PolicyChunk> chunks);
    List<RetrievedChunk> vectorSearch(float[] queryVector, MetadataFilter filter, int topK);
    List<RetrievedChunk> keywordSearch(String queryText, MetadataFilter filter, int topK);
    int size();
}
