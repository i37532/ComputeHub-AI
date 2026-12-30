-- ComputeHub-AI PostgreSQL + PGVector RAG 与分层记忆表结构
CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE IF NOT EXISTS policy_chunks (
    id VARCHAR(64) PRIMARY KEY,
    doc_id VARCHAR(64) NOT NULL,
    title VARCHAR(256) NOT NULL,
    content TEXT NOT NULL,
    keywords TEXT NOT NULL DEFAULT '',
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    region VARCHAR(32) NOT NULL DEFAULT 'GLOBAL',
    category VARCHAR(32) NOT NULL DEFAULT 'GENERAL',
    effective_from DATE,
    effective_to DATE,
    embedding vector(256) NOT NULL,
    content_tsv tsvector GENERATED ALWAYS AS (
        to_tsvector('simple', coalesce(title, '') || ' ' || coalesce(keywords, '') || ' ' || coalesce(content, ''))
    ) STORED,
    metadata JSONB NOT NULL DEFAULT '{}'::jsonb
);

-- HNSW 向量索引（余弦距离）
CREATE INDEX IF NOT EXISTS idx_policy_chunks_embedding_hnsw
    ON policy_chunks USING hnsw (embedding vector_cosine_ops)
    WITH (m = 16, ef_construction = 64);

-- 全文倒排索引（关键词检索）
CREATE INDEX IF NOT EXISTS idx_policy_chunks_content_tsv
    ON policy_chunks USING gin (content_tsv);

-- 业务状态 / 区域 / 分类元数据过滤索引
CREATE INDEX IF NOT EXISTS idx_policy_chunks_meta
    ON policy_chunks (status, region, category);

-- L2 会话摘要表
CREATE TABLE IF NOT EXISTS session_memory_summary (
    session_id VARCHAR(64) PRIMARY KEY,
    tenant_id VARCHAR(64) NOT NULL,
    summary_text TEXT NOT NULL,
    compressed_turns INT NOT NULL DEFAULT 0,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- L3 用户长期偏好表
CREATE TABLE IF NOT EXISTS user_long_term_preference (
    tenant_id VARCHAR(64) NOT NULL,
    pref_key VARCHAR(64) NOT NULL,
    pref_value VARCHAR(256) NOT NULL,
    confidence DOUBLE PRECISION NOT NULL DEFAULT 0.9,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (tenant_id, pref_key)
);
