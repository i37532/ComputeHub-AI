package com.computehub.rag;

import com.computehub.config.ComputeHubProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.stereotype.Component;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;

/**
 * 生产/real 模式：基于 PostgreSQL + PGVector (HNSW) 与 tsvector (GIN) 执行 SQL 级元数据过滤与双路混合检索。
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "computehub.infra.mode", havingValue = "real")
public class PgVectorPolicyStore implements PolicyVectorStore {

    private final JdbcTemplate pgJdbc;
    private final ObjectMapper objectMapper;

    public PgVectorPolicyStore(ComputeHubProperties props, ObjectMapper objectMapper) {
        DriverManagerDataSource ds = new DriverManagerDataSource();
        ds.setDriverClassName("org.postgresql.Driver");
        ds.setUrl(props.getPgvector().getJdbcUrl());
        ds.setUsername(props.getPgvector().getUsername());
        ds.setPassword(props.getPgvector().getPassword());
        this.pgJdbc = new JdbcTemplate(ds);
        this.objectMapper = objectMapper;
    }

    @Override
    public void upsertAll(List<PolicyChunk> chunks) {
        String sql = """
                INSERT INTO policy_chunks
                    (id, doc_id, title, content, keywords, status, region, category, effective_from, effective_to, embedding, metadata)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::vector, ?::jsonb)
                ON CONFLICT (id) DO UPDATE SET
                    title = EXCLUDED.title,
                    content = EXCLUDED.content,
                    keywords = EXCLUDED.keywords,
                    status = EXCLUDED.status,
                    region = EXCLUDED.region,
                    category = EXCLUDED.category,
                    effective_from = EXCLUDED.effective_from,
                    effective_to = EXCLUDED.effective_to,
                    embedding = EXCLUDED.embedding,
                    metadata = EXCLUDED.metadata
                """;
        for (PolicyChunk c : chunks) {
            try {
                String kw = c.getKeywords() == null ? "" : String.join(" ", c.getKeywords());
                String metaJson = objectMapper.writeValueAsString(c.getMetadata() == null ? Map.of() : c.getMetadata());
                pgJdbc.update(sql,
                        c.getId(), c.getDocId(), c.getTitle(), c.getContent(), kw,
                        c.getStatus(), c.getRegion(), c.getCategory(),
                        c.getEffectiveFrom(), c.getEffectiveTo(),
                        toVectorLiteral(c.getEmbedding()), metaJson);
            } catch (Exception e) {
                log.error("Failed to upsert chunk id={}", c.getId(), e);
            }
        }
    }

    @Override
    public List<RetrievedChunk> vectorSearch(float[] queryVector, MetadataFilter filter, int topK) {
        StringBuilder sql = new StringBuilder("""
                SELECT id, doc_id, title, content, keywords, status, region, category, effective_from, effective_to,
                       1 - (embedding <=> ?::vector) AS vec_score
                FROM policy_chunks
                WHERE 1=1
                """);
        List<Object> params = new ArrayList<>();
        params.add(toVectorLiteral(queryVector));
        appendFilter(sql, params, filter);
        sql.append(" ORDER BY embedding <=> ?::vector ASC LIMIT ?");
        params.add(toVectorLiteral(queryVector));
        params.add(topK);
        return pgJdbc.query(sql.toString(), (rs, i) -> {
            double score = rs.getDouble("vec_score");
            return RetrievedChunk.builder().chunk(mapRow(rs)).score(score).vectorScore(score).build();
        }, params.toArray());
    }

    @Override
    public List<RetrievedChunk> keywordSearch(String queryText, MetadataFilter filter, int topK) {
        StringBuilder sql = new StringBuilder("""
                SELECT id, doc_id, title, content, keywords, status, region, category, effective_from, effective_to,
                       ts_rank_cd(content_tsv, plainto_tsquery('simple', ?)) AS kw_score
                FROM policy_chunks
                WHERE content_tsv @@ plainto_tsquery('simple', ?)
                """);
        List<Object> params = new ArrayList<>();
        params.add(queryText);
        params.add(queryText);
        appendFilter(sql, params, filter);
        sql.append(" ORDER BY kw_score DESC LIMIT ?");
        params.add(topK);
        return pgJdbc.query(sql.toString(), (rs, i) -> {
            double score = rs.getDouble("kw_score");
            return RetrievedChunk.builder().chunk(mapRow(rs)).score(score).bm25Score(score).build();
        }, params.toArray());
    }

    @Override
    public int size() {
        Integer cnt = pgJdbc.queryForObject("SELECT COUNT(*) FROM policy_chunks", Integer.class);
        return cnt == null ? 0 : cnt;
    }

    private void appendFilter(StringBuilder sql, List<Object> params, MetadataFilter filter) {
        if (filter == null) return;
        if (filter.getStatus() != null && !filter.getStatus().isBlank()) {
            sql.append(" AND status = ?");
            params.add(filter.getStatus());
        }
        if (filter.getRegion() != null && !filter.getRegion().isBlank()) {
            sql.append(" AND (region = ? OR region = 'GLOBAL')");
            params.add(filter.getRegion());
        }
        if (filter.getCategory() != null && !filter.getCategory().isBlank()) {
            sql.append(" AND category = ?");
            params.add(filter.getCategory());
        }
    }

    private PolicyChunk mapRow(ResultSet rs) throws SQLException {
        String kw = rs.getString("keywords");
        return PolicyChunk.builder()
                .id(rs.getString("id"))
                .docId(rs.getString("doc_id"))
                .title(rs.getString("title"))
                .content(rs.getString("content"))
                .keywords(kw == null || kw.isBlank() ? List.of() : Arrays.asList(kw.split("\\s+")))
                .status(rs.getString("status"))
                .region(rs.getString("region"))
                .category(rs.getString("category"))
                .effectiveFrom(rs.getDate("effective_from") == null ? null : rs.getDate("effective_from").toLocalDate())
                .effectiveTo(rs.getDate("effective_to") == null ? null : rs.getDate("effective_to").toLocalDate())
                .build();
    }

    private String toVectorLiteral(float[] vec) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < vec.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(vec[i]);
        }
        return sb.append(']').toString();
    }
}
