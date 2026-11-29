package com.finalproj.orbitflow.chatbot.manual.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * 챗봇 키워드 검색(BM25)용 매뉴얼 청크 원문.
 *
 * <p>업로드 때 Chroma 에 저장한 청크와 1:1 로 대응한다. (file_id, chunk_index) 가 Chroma 메타데이터의
 * (file_id, index) 와 같다. 청크는 업로드 후 바뀌지 않으며, 매뉴얼을 고치면 새 파일로 다시 올린다.</p>
 *
 * @author : rlagkdus
 * @filename : ManualChunk
 * @since : 2026. 11. 29.
 */
@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(name = "manual_chunk",
        uniqueConstraints = @UniqueConstraint(name = "uk_manual_chunk_file_index", columnNames = {"file_id", "chunk_index"}),
        indexes = @Index(name = "idx_manual_chunk_company_file", columnList = "company_id, file_id"))
public class ManualChunk {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "company_id", nullable = false)
    private Long companyId;

    @Column(name = "category_id", nullable = false)
    private Long categoryId;

    @Column(name = "file_id", nullable = false)
    private Long fileId;

    @Column(name = "chunk_index", nullable = false)
    private Integer chunkIndex;

    @Column(name = "content", nullable = false, columnDefinition = "TEXT")
    private String content;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Builder
    private ManualChunk(Long companyId, Long categoryId, Long fileId, Integer chunkIndex, String content) {
        this.companyId = companyId;
        this.categoryId = categoryId;
        this.fileId = fileId;
        this.chunkIndex = chunkIndex;
        this.content = content;
    }

    @PrePersist
    void onCreate() {
        if (createdAt == null) createdAt = Instant.now();
    }
}
