package com.computehub.rag;

public interface EmbeddingClient {
    float[] embed(String text);
    int dimensions();
}
