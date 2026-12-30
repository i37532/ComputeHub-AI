package com.computehub.rag;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RetrievedChunk {
    private PolicyChunk chunk;
    private double score;
    private double vectorScore;
    private double bm25Score;
}
