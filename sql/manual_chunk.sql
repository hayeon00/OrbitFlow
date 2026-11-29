-- 챗봇 키워드 검색용 manual_chunk 테이블 - 기존 DB에 한 번 실행 (prod 는 ddl-auto: none)
-- sql/create.sql 에도 동일한 정의가 있습니다.
use orbitflow;

-- 챗봇 키워드 검색(BM25)용 매뉴얼 청크 원문. Chroma 벡터와 (file_id, chunk_index) 로 1:1 대응한다.
-- 설계: docs/rag-chunking-eval/06-hybrid-search-production-design.md
CREATE TABLE IF NOT EXISTS manual_chunk
(
    id          BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '청크 ID (PK)',
    company_id  BIGINT      NOT NULL COMMENT '회사 아이디',
    category_id BIGINT      NOT NULL COMMENT '매뉴얼 카테고리 아이디',
    file_id     BIGINT      NOT NULL COMMENT '매뉴얼 파일 아이디 (Chroma 메타데이터 file_id 와 같음)',
    chunk_index INT         NOT NULL COMMENT '분할 순서 (Chroma 메타데이터 index 와 같음)',
    content     TEXT        NOT NULL COMMENT '청크 원문 (Chroma 에 저장한 텍스트와 같음)',
    created_at  DATETIME(6) NOT NULL COMMENT '등록일',

    CONSTRAINT uk_manual_chunk_file_index UNIQUE (file_id, chunk_index),
    INDEX idx_manual_chunk_company_file (company_id, file_id),

    CONSTRAINT fk_manual_chunk_company
        FOREIGN KEY (company_id) REFERENCES company (id)
            ON DELETE CASCADE,

    CONSTRAINT fk_manual_chunk_file
        FOREIGN KEY (file_id) REFERENCES file (id)
            ON DELETE CASCADE
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci;

