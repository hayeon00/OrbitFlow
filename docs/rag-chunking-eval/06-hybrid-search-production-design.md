# 하이브리드 검색 운영 반영 설계

작성일: 2026-11-29
상태: 설계안 (구현 전)
근거: [03-final-report.md](03-final-report.md) 부록 3. 확대 test에서 하이브리드 정확도 88.2% → 94.1%(+5.9%p), 토큰 +1%, 사실 왜곡 동률로 사전 채택 기준을 충족했다.

## 1. 목표와 범위

**목표**: 평가에서 검증한 검색 방식(벡터 상위 50 + BM25 상위 50을 RRF로 결합)을 운영 `ChatService`에 그대로 넣는다.

**원칙**

1. **평가한 로직과 운영 로직이 같아야 한다.** 토큰화, BM25 값, RRF 상수, 후보 수를 바꾸지 않는다. 평가 코드가 운영 클래스를 직접 쓰도록 바꿔 둘이 어긋나지 않게 한다.
2. **끄고 켤 수 있어야 한다.** 설정 하나로 기존 벡터 검색으로 되돌린다.
3. **회사 간 데이터가 섞이면 안 된다.** 키워드 검색에도 회사·카테고리·활성 파일 조건을 똑같이 건다.

**범위 밖**: 청킹 설정 변경(500/100 유지), 프롬프트 변경, 재순위 모델, 형태소 분석기 도입.

## 2. 현재 구조

| 단계 | 위치 | 내용 |
|---|---|---|
| 업로드 | [ManualUploadService.java:90](../../src/main/java/com/finalproj/orbitflow/chatbot/manual/service/ManualUploadService.java:90) | 파싱 → `recursive(500,100)` 분할(196행) → 파일 저장 → Chroma 저장(200행) → `manual_metadata` 저장(156행) |
| 삭제 | [ManualUploadService.java:249](../../src/main/java/com/finalproj/orbitflow/chatbot/manual/service/ManualUploadService.java:249) | 메타데이터를 DELETE·비활성으로 바꾸고 Chroma 벡터 삭제 |
| 활성 전환 | [ManualUploadService.java:275](../../src/main/java/com/finalproj/orbitflow/chatbot/manual/service/ManualUploadService.java:275) | `is_active`만 바뀜. 벡터는 그대로 |
| 검색 | [ChatService.java:232](../../src/main/java/com/finalproj/orbitflow/chatbot/chatbot/service/ChatService.java:232) | 활성 매뉴얼 조회 → 필터 검색 50개(272행) → 활성 파일만 남김(294행) → 상위 5개(302행) → 앞뒤 청크(377행) → LLM |

운영 환경(`k8s/app/app-deploy.yaml`)은 **앱 2대**, Chroma 1대(0.4.21), MySQL(RDS)입니다. Chroma 0.4.21에는 키워드 검색 기능이 없습니다.

## 3. 키워드 색인을 어디에 둘 것인가

| 안 | 방식 | 장점 | 단점 |
|---|---|---|---|
| **A. MySQL에 청크 원문 저장 + 앱에서 BM25 계산** (권장) | 새 테이블 `manual_chunk`에 청크 원문을 저장하고, 질문이 오면 활성 파일의 청크를 읽어 앱 메모리에서 BM25를 계산한다 | 평가한 BM25와 **완전히 같은 계산**. 메타데이터와 같은 트랜잭션으로 저장. 앱이 여러 대여도 데이터가 하나 | 질문마다 청크를 읽어야 함 → 캐시 필요. 청크가 수만 개를 넘으면 메모리 부담 |
| B. MySQL FULLTEXT(ngram 파서) | `MATCH ... AGAINST`로 검색 | DB가 색인을 관리. 규모가 커도 버팀 | InnoDB 점수는 BM25가 아니어서 **평가 결과를 그대로 믿을 수 없음**. 다시 평가해야 함. RDS 파라미터(ngram_token_size) 확인 필요 |
| C. 앱 메모리 색인을 Chroma에서 재구성 | 앱 시작 시 Chroma의 모든 문서를 읽어 색인 | 테이블 추가 없음 | LangChain4j 0.35에 전체 조회 API가 없음. 앱 2대의 색인을 맞추기 어려움 |
| D. OpenSearch 등 검색 엔진 추가 | 한국어 분석기(nori) 사용 | 기능이 가장 강함 | 인프라가 하나 늘어남. 현재 규모에 과함 |

**A안을 권장합니다.** 이유는 세 가지입니다.

1. 평가에서 측정한 수치가 운영에서도 그대로 유효한 유일한 안입니다.
2. 매뉴얼은 회사별로 수십~수백 개 청크 수준이라 메모리 계산으로 충분합니다. 이번 매뉴얼은 3.2만 자에 청크 94개였습니다.
3. 새 인프라 없이 기존 MySQL과 트랜잭션 경계 안에서 끝납니다.

B·D안은 카테고리당 청크가 수만 개를 넘을 때 다시 검토합니다(9장).

## 4. 데이터 설계

`sql/create.sql`의 `manual_metadata`(1477행) 뒤에 추가합니다. 운영은 `ddl-auto: none`이므로 배포 전에 스크립트를 수동으로 적용합니다.

```sql
CREATE TABLE manual_chunk
(
    id          BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '청크 ID (PK)',
    company_id  BIGINT   NOT NULL COMMENT '회사 ID',
    category_id BIGINT   NOT NULL COMMENT '매뉴얼 카테고리 ID',
    file_id     BIGINT   NOT NULL COMMENT '매뉴얼 파일 ID (Chroma 메타데이터 file_id 와 같음)',
    chunk_index INT      NOT NULL COMMENT '분할 순서 (Chroma 메타데이터 index 와 같음)',
    content     TEXT     NOT NULL COMMENT '청크 원문 (Chroma 에 저장한 텍스트와 같음)',
    created_at  DATETIME(6) NOT NULL,
    CONSTRAINT uk_manual_chunk_file_index UNIQUE (file_id, chunk_index)
) COMMENT '챗봇 키워드 검색용 매뉴얼 청크 원문';

CREATE INDEX idx_manual_chunk_company_file ON manual_chunk (company_id, file_id);
```

- `(file_id, chunk_index)`가 Chroma 벡터와 1:1로 대응합니다. 결합할 때 이 쌍을 같은 청크의 식별자로 씁니다. 평가 코드의 `파일ID:청크번호`와 같은 방식입니다.
- 청크는 업로드 후 바뀌지 않습니다. 매뉴얼을 고치면 새 파일로 다시 올립니다(매뉴얼 13.4). 수정 컬럼은 두지 않습니다.
- 엔티티 `ManualChunk`, 리포지토리 `ManualChunkRepository`를 추가합니다.
  - `findByCompanyIdAndFileIdIn(companyId, fileIds)`
  - `deleteByCompanyIdAndFileId(companyId, fileId)`
  - `countByFileId(fileId)`

## 5. 코드 설계

### 5.1 패키지

평가 코드의 `HybridSearch`를 운영으로 옮기고, 평가 코드는 운영 클래스를 가져다 씁니다.

```
chatbot/chatbot/search/
├─ KoreanBigramTokenizer   문자 2-gram 토큰화 (HybridSearch.tokens 그대로)
├─ Bm25Index               k1=1.2, b=0.75 (HybridSearch.Bm25Index 그대로)
├─ RrfFusion               k=60, 동점은 벡터 순위 우선 (HybridSearch.rrf 그대로)
├─ KeywordSearchService    활성 파일 청크 로드 + 캐시 + BM25 상위 50
└─ RetrievalProperties     chatbot.retrieval.mode = vector | hybrid
```

`HybridSearchTest`의 단위 테스트 4개는 운영 테스트 쪽으로 옮겨 기본 빌드에서 계속 돌게 합니다.

### 5.2 쓰기 경로 (업로드·삭제)

**업로드**: `uploadAndIndexingManual` 마지막 단계에서 메타데이터와 청크를 **같은 트랜잭션**으로 저장합니다.

```
파싱·분할 → 파일 저장 → Chroma 저장 → [트랜잭션] manual_metadata 저장 + manual_chunk 저장
```

- 청크 원문은 Chroma에 넣은 `segments` 목록 그대로입니다. `chunk_index`는 분할기가 넣은 `index` 메타데이터(문자열)를 정수로 바꿔 씁니다. 평가 코드와 `ManualContextBuilder.indexOf`가 읽는 값과 같습니다. 같은 분할 결과를 쓰므로 벡터와 원문이 어긋날 수 없습니다.
- 청크 저장이 실패하면 메타데이터도 롤백되어 매뉴얼이 활성 목록에 들어가지 않습니다. 남는 Chroma 벡터는 기존 보상 처리와 같은 방식으로 지웁니다(`chromaVectorService.deleteByFileId`).

**삭제**: `deleteManual`에서 `manual_chunk`도 지웁니다. 검색은 활성 파일만 대상으로 하므로, 삭제에 실패해도 답변에는 쓰이지 않습니다. 저장 공간 정리가 목적입니다.

**활성·비활성 전환**: 바꿀 것이 없습니다. 검색 때 활성 파일 목록으로 거르기 때문입니다.

### 5.3 읽기 경로 (`ChatService.doAnswer`)

바뀌는 곳은 294행(활성 파일만 남김)과 302행(상위 5개) 사이 한 군데입니다.

```java
List<EmbeddingMatch<TextSegment>> activeMatches = ...;            // 기존: 벡터 50개 중 활성 파일만

if (retrieval.isHybrid()) {
    List<EmbeddingMatch<TextSegment>> keyword =
            keywordSearchService.search(companyId, activeByFileId.keySet(), question, SEARCH_CANDIDATES);
    activeMatches = RrfFusion.fuse(activeMatches, keyword, SEARCH_CANDIDATES);  // (file_id, index) 기준 결합
}

List<EmbeddingMatch<TextSegment>> selected =
        ManualContextBuilder.selectTopDistinct(activeMatches, CONTEXT_TOP_K);   // 이하 기존 그대로
```

- **앞뒤 청크 조회(377행)는 바꾸지 않습니다.** 키워드 검색으로만 들어온 청크도 `file_id`와 `index` 메타데이터를 가지므로 기존 조회가 그대로 동작합니다.
- 키워드 검색 결과는 `manual_chunk` 행으로 `TextSegment`를 만듭니다. 메타데이터는 `company_id`, `category_id`, `file_id`, `index`로 Chroma와 같습니다. 그래서 `ManualContextBuilder`(출처 표시, 문서 블록 조립)는 수정하지 않습니다.
- 키워드 검색에서 예외가 나면 경고 로그를 남기고 **벡터 결과만으로 계속 답합니다**. 키워드 검색 실패 때문에 챗봇 답변 전체가 실패하면 안 됩니다.

### 5.4 캐시

BM25는 같은 카테고리의 활성 청크 전체를 기준으로 계산합니다. 질문마다 DB에서 읽지 않도록 앱 메모리에 색인을 캐시합니다.

- **캐시 키 = (회사 ID, 정렬한 활성 file_id 목록)**
- 청크는 바뀌지 않으므로, 같은 파일 묶음이면 색인도 항상 같습니다.
- 매뉴얼을 올리거나 지우거나 활성을 바꾸면 활성 파일 목록이 달라져 **자동으로 다른 키**가 됩니다. 별도의 무효화 처리가 필요 없습니다.
- 앱 2대가 각자 캐시를 가져도 같은 키면 같은 색인이므로 결과가 어긋나지 않습니다. Redis로 동기화할 필요가 없습니다.
- 크기 제한: 항목 수 기준 LRU(예: 200개). 현재 의존성에 Caffeine이 없으므로 `LinkedHashMap` LRU로 충분하고, 필요하면 Caffeine을 추가합니다.
- `ChatService`는 이미 질문마다 활성 매뉴얼 목록을 조회합니다(240행 부근). 그래서 키를 만드는 데 드는 추가 DB 조회는 없습니다.

### 5.5 설정

```yaml
chatbot:
  retrieval:
    mode: vector    # vector | hybrid. 백필과 검증이 끝나기 전에는 vector
```

`vector`이면 지금과 완전히 같은 경로입니다. 문제가 생기면 이 값만 바꿔 재시작하면 되돌아갑니다.

## 6. 기존 매뉴얼 백필

이미 운영에 올라간 매뉴얼에는 `manual_chunk` 행이 없습니다.

- **방법**: 저장된 원본 파일(`manual_metadata.file_path`)을 `FileService`로 내려받아, 업로드와 같은 파서와 `recursive(500,100)`로 다시 분할해 저장합니다. 분할기는 같은 입력에 같은 결과를 내므로 Chroma 벡터와 `chunk_index`가 맞습니다. 평가에서 운영 업로드 경로와 직접 분할 결과가 94개 모두 같음을 확인했습니다.
- **검증**: 파일마다 `manual_chunk` 개수와 Chroma 벡터 개수(같은 `file_id` 필터)를 비교합니다. 다르면 그 파일은 백필하지 않고 로그로 남깁니다.
- **실행 방식**: 관리자 전용 1회성 엔드포인트 또는 배치 중 하나. 앱이 2대이므로 배치로 한다면 기존 ShedLock을 씁니다.
- **누락 대비**: 어떤 활성 파일에 청크 행이 없으면, 그 파일은 키워드 검색에서 빠지고 벡터 검색으로만 찾습니다. `[RAG_KEYWORD_MISSING_CHUNKS]` 경고 로그를 남깁니다.

## 7. 관측 지표 (로그)

기존 `[RAG_PERFORMANCE]` 로그에 다음을 추가합니다.

| 항목 | 목적 |
|---|---|
| `mode` | vector / hybrid 구분 |
| `keywordMs` | 키워드 검색 시간(캐시 적중 여부 포함) |
| `selectedFrom` | 상위 5개가 벡터에서만 / 키워드에서만 / 양쪽에서 온 개수 |
| 거절 비율 | `NO_RESULT` 응답 비율. 잘못된 거절이 줄었는지 확인 |
| `[RAG_NO_CITATION]` 비율 | 출처 표기가 줄지 않았는지 확인 |

T090처럼 **매뉴얼에 없는 질문에 키워드가 겹치는 규칙을 끌어와 단정하는 경우**가 늘 수 있습니다. 운영 질문 로그에서 거절 비율이 눈에 띄게 줄면, 그중 일부를 직접 확인합니다.

## 8. 검증 계획

| 단계 | 내용 | 비용 |
|---|---|---|
| 단위 테스트 | 토큰화·BM25·RRF(기존 4개 이전), 캐시 키, 키워드 검색 실패 시 벡터로 계속 진행 | 0 |
| 리포지토리 테스트 | Testcontainers MySQL로 `manual_chunk` 저장·조회·삭제, 회사 필터 | 0 |
| 회사 분리 테스트 | 회사 A의 질문에 회사 B의 청크가 절대 나오지 않음 | 0 |
| 평가 재실행 | 평가 테스트를 **운영 `ChatService`의 hybrid 모드**로 돌린다. 테스트용 래퍼 대신 운영 경로를 쓴다. 검색 단계는 무료로 수치가 같은지 확인하고, 답변 단계는 test2를 1회 돌려 결과가 비슷한지 확인한다 | 검색 0, 답변 약 $0.05 |
| 개발 서버 | dev에서 `hybrid`로 켜고 매뉴얼 업로드·삭제·활성 전환 후 질문 | 0 |

평가 재실행에서 정확도가 평가값(94.1%)보다 크게 낮으면, 옮기면서 로직이 달라진 것이므로 배포하지 않습니다.

## 9. 위험과 대응

| 위험 | 대응 |
|---|---|
| 평가 로직과 운영 로직이 달라짐 | 평가 코드가 운영 클래스를 직접 쓰게 바꾸고, 8장의 평가 재실행으로 확인 |
| 회사 간 데이터 노출 | 키워드 검색 대상 = `ChatService`가 회사·카테고리로 이미 걸러 낸 활성 파일 목록. SQL에도 `company_id` 조건을 이중으로 건다 |
| 백필 누락 | 청크 수와 벡터 수 비교. 누락 파일은 벡터 검색만 사용하고 로그를 남긴다 |
| 근거 없는 단정 증가(T090 유형) | 7장 로그로 모니터링. 늘어나면 `vector`로 되돌린다 |
| 메모리 | 청크 1개 약 1KB, 색인을 포함해도 카테고리당 수 MB 수준. LRU로 상한 |
| 규모 증가 | 카테고리당 청크가 수만 개를 넘거나 키워드 검색이 50ms를 넘으면 B안(FULLTEXT) 또는 D안(검색 엔진)을 다시 평가 |

## 10. 작업 순서

1. **코드 이동과 테이블 추가** (동작 변화 없음, `mode: vector`)
   - `search` 패키지 생성, 평가 코드가 운영 클래스를 쓰도록 변경
   - `manual_chunk` 테이블·엔티티·리포지토리
   - 업로드·삭제 시 청크 저장·삭제
2. **백필 도구와 검증** (기존 매뉴얼 청크 생성, 벡터 수와 비교)
3. **읽기 경로** (`KeywordSearchService`, `ChatService` 결합, 로그, 단위·회사 분리 테스트)
4. **평가 재실행** (운영 경로로 수치 재확인)
5. **dev에서 hybrid 켜기 → 운영 백필 → 운영에서 hybrid 켜기**
6. **1~2주 모니터링** 후 기본값을 `hybrid`로

## 11. 결정이 필요한 것

| 항목 | 권장 | 대안 |
|---|---|---|
| 키워드 색인 위치 | A. MySQL 원문 + 앱 BM25 | B. FULLTEXT(재평가 필요) |
| 백필 실행 방식 | 관리자 전용 1회성 엔드포인트(실행 시점을 사람이 정함) | ShedLock 배치 |
| 운영 기본값 | 백필·모니터링 후 `hybrid` | 계속 `vector`로 두고 회사별로 켜기 |

## 12. 진행 상황

### 1단계 완료 (2026-11-29, 동작 변화 없음)

| 항목 | 파일 |
|---|---|
| 검색 로직 운영 이동 | `chatbot/chatbot/search/KoreanBigramTokenizer`, `Bm25Index`, `RrfFusion` |
| 평가 코드가 운영 클래스 사용 | `eval/chunking/HybridSearch` (토큰화·BM25·RRF를 운영 클래스에 위임) |
| 테이블 | `sql/create.sql`(신규 설치), `sql/manual_chunk.sql`(기존 DB에 1회 실행) |
| 엔티티·리포지토리 | `ManualChunk`, `ManualChunkRepository` (조회·삭제에 항상 회사 ID 조건) |
| 업로드 | 메타데이터와 청크 원문을 같은 트랜잭션에 저장. 실패하면 벡터와 원본 파일 정리 |
| 삭제 | 청크 원문도 삭제 |

검증:

- 챗봇 테스트 42개 통과(평가용 4개는 환경 변수가 없어 건너뜀). 새 테스트는 다음과 같습니다.
  - `KeywordSearchComponentsTest` 4개
  - `ManualChunkRepositoryTest` 4개(Testcontainers MySQL, 회사 분리 포함)
  - `ManualSyncServiceTest` 2개(청크 원문·index가 Chroma와 같음, 저장 실패 시 정리)
- 운영 클래스로 바꾼 뒤 확대 test 검색 단계를 다시 돌렸습니다(`results/online/phase1-recheck-test2/`, 임베딩 비용 0).
  - 벡터·BM25·하이브리드의 집계 지표가 이전 실행과 모두 같았습니다.
  - BM25는 85문항 모두 상위 10개가 같았습니다.
  - 벡터 1문항(T014)과 하이브리드 1문항(T056)의 9~10위가 달랐습니다. 이는 Chroma 근사 검색(HNSW)이 컬렉션마다 조금씩 다른 후보를 돌려주기 때문이며, 운영 클래스 이동과는 관계없습니다.
- 오프라인 평가: 운영 업로드 경로로 만든 청크 94개가 직접 분할한 결과와 같다는 확인을 다시 통과했습니다.

### 2단계 완료 (2026-11-29, 동작 변화 없음)

| 항목 | 파일 |
|---|---|
| 파싱·분할 공용화 | `ManualDocumentProcessor`. 업로드와 백필이 같은 코드로 분할하도록 `ManualUploadService`에서 분리 |
| 백필 서비스 | `ManualChunkBackfillService` |
| 실행 엔드포인트 | `POST /api/system/manual-chunks/backfill?dryRun=true\|false` (`ManualChunkBackfillController`, `TEAM_ORBIT` 전용) |
| 조회 쿼리 | `ManualRepository.findAllNotDeleted` (모든 회사, 비활성 포함) |

백필 동작:

1. 삭제되지 않은 매뉴얼마다 이미 청크가 있으면 건너뜁니다(`ALREADY_PRESENT`). 여러 번 실행해도 안전합니다.
2. 저장된 원본 파일을 업로드와 같은 코드로 다시 분할합니다.
3. 같은 회사·파일의 Chroma 벡터를 읽어 개수, index, 원문이 모두 같은지 비교합니다. 하나라도 다르면 저장하지 않고 `MISMATCH`로 보고합니다. Chroma에서 벡터를 읽으려면 질의 벡터가 필요하므로 파일마다 임베딩 API를 한 번 호출합니다(청크 1개 분량).
4. `dryRun=true`(기본값)이면 비교까지만 하고 결과(`WOULD_BACKFILL`)를 돌려줍니다. `false`면 파일마다 별도 트랜잭션으로 저장합니다(`BACKFILLED`). 한 파일이 실패해도(`FAILED`) 나머지는 계속 처리합니다.
5. 두 번 동시에 실행되면 `(file_id, chunk_index)` 유일 제약 때문에 늦은 쪽이 `FAILED`가 되고, 다시 실행하면 `ALREADY_PRESENT`가 됩니다.

검증:

- 챗봇 테스트 49개 통과(평가용 4개 건너뜀). 새 테스트는 `ManualChunkBackfillServiceTest` 7개입니다.
  - 저장, dryRun, 이미 있음, 벡터 수 불일치, 원문 불일치, 한 파일 실패 시 계속 진행, 다른 회사 벡터 제외
- `ManualChunkBackfillChromaCheckTest`(실제 Chroma, 환경 변수 `RAG_BACKFILL_CHROMA_CHECK=true`로 실행, 비용 0)
  - 실제 매뉴얼을 운영 업로드 경로로 Chroma에 저장한 뒤 백필했습니다.
  - 94개 청크 모두 index·원문이 일치해 `BACKFILLED`가 됐습니다.
  - 업로드 때 저장했을 원문과 백필로 저장한 원문도 같았습니다.
- 확장자 목록 위치가 바뀌어 `ManualFactConsistencyTest`의 코드 참조 경로를 고쳤습니다. 규칙 자체는 바뀌지 않았습니다.

운영 실행 순서(3단계 배포 때):

1. `sql/manual_chunk.sql` 적용
2. 새 버전 배포. 이후 올라오는 매뉴얼은 청크가 자동 저장됩니다
3. `dryRun=true`로 호출해 `MISMATCH`·`FAILED`가 없는지 확인합니다
4. `dryRun=false`로 호출합니다
5. 다시 `dryRun=true`를 호출해 모두 `ALREADY_PRESENT`인지 확인합니다

아직 확인하지 않은 것: 로컬·dev DB와 S3 저장소에서 엔드포인트로 직접 실행해 보지는 않았습니다(테스트는 저장소를 가짜 객체로, Chroma만 실제로 사용).

### 3단계 완료 (2026-11-29, 기본값 vector라 동작 변화 없음)

| 항목 | 파일 |
|---|---|
| 키워드 검색 | `search/KeywordSearchService` (manual_chunk → BM25, 캐시 키 = 회사 + 정렬한 활성 file_id, LRU 200) |
| 검색 방식 스위치 | `search/HybridRetrieval` (`vector` / `hybrid`, 잘못된 값이면 기동 실패) |
| ChatService 연결 | 활성 파일 필터 다음, 상위 5개 선택 전에 `hybridRetrieval.apply(...)` 한 줄. 앞뒤 청크 조회·문맥 조립·출처 표시는 그대로 |
| 설정 | `application.yml` `chatbot.retrieval.mode: ${CHATBOT_RETRIEVAL_MODE:vector}` |
| 로그 | 기동 시 `[RAG_RETRIEVAL_MODE]`. hybrid일 때 질문마다 `[RAG_HYBRID] keywordMs, keywordHits, fallback, selected=vectorOnly/keywordOnly/both`. 백필 전 파일은 `[RAG_KEYWORD_MISSING_CHUNKS]`, 키워드 검색 실패는 `[RAG_KEYWORD_SEARCH_FAILED]` |
| 평가 연결(4단계용) | `ChunkingOnlineEvaluationTest`에 `RAG_CHUNK_RETRIEVER=prod_hybrid` 추가. 운영 `HybridRetrieval`·`KeywordSearchService`를 그대로 쓰고 manual_chunk 저장소만 가짜 객체로 대신함 |

설계에서 바꾼 점: 청크가 없는 활성 파일(백필 전)이 섞인 묶음은 **캐시하지 않습니다**. 캐시하면 백필 후에도 같은 키로 옛 색인이 남기 때문입니다. 백필이 끝나면 다음 질문부터 바로 반영됩니다.

검증:

- 챗봇 테스트 62개 통과(5개는 환경 변수가 필요한 평가·Chroma 확인 테스트라 건너뜀). 새 테스트는 다음과 같습니다.
  - `HybridRetrievalTest` 4개: vector 그대로, hybrid 결합, 키워드 실패 시 벡터 유지, 설정값 검증
  - `KeywordSearchServiceTest` 6개: 메타데이터 형식, 다른 회사 청크 제외, 캐시 키, 백필 전 파일 미캐시, 빈 입력, LRU 상한
  - `ChatServiceRagTest` 2개: hybrid에서 벡터가 놓친 표 행이 프롬프트에 들어감·활성 파일만 조회·앞뒤 청크 조회 유지, vector에서는 키워드 검색 안 함
- 프로젝트 전체 테스트: 283개 중 19개 실패. 모두 근태 모듈이며 이번 변경과 관계없습니다.
  - 14개(`CommuteServiceHalfDayTest` 7, `CommuteServiceFullDayWorkEventTest` 3, `AttendanceDefaultRuleServiceIntegrationTest` 3, `LeaveGrantIntegrationTest` 1)는 변경 전 커밋(c72ec14a)을 별도 폴더로 꺼내 돌려도 똑같이 실패했습니다.
  - 5개는 스프링 컨텍스트 테스트가 개발용 Chroma(8000)와 Redis(6379)에 연결하지 못한 것이었습니다. 평가 전용 Chroma와 임시 Redis를 붙여 다시 돌리자 컨텍스트가 정상 기동했고(`[RAG_RETRIEVAL_MODE] mode=VECTOR`), `AttendanceRuleEventIntegrationTest` 3개가 통과했습니다. 남은 2개(`CommuteConcurrencyTest`, `CommuteCheckOutConcurrencyTest`)는 기동 후 출퇴근 로직("출근 기록을 불러올 수 없습니다")에서 실패했습니다.

### 4단계 완료 (2026-11-29, 운영 경로로 평가 재실행)

확대 test 93문항을 운영 `ChatService` + `HybridRetrieval` + `KeywordSearchService` 경로로 1회 실행했습니다(`RAG_CHUNK_RETRIEVER=prod_hybrid`, 결과 `results/online/test2-answer-prod_hybrid/`, 비용 약 $0.053). manual_chunk 저장소만 가짜 객체로 대신했습니다.

| 지표 (사람 확인) | 벡터 3회 | 평가 래퍼 하이브리드 3회 | **운영 경로 하이브리드 1회** |
|---|---|---|---|
| 정확도 (답변 가능 85) | 88.2% | 94.1% | **94.1%** |
| 근거 컨텍스트 포함 | 87.1% | 94.1% | 94.1% |
| 잘못된 거부 | 4.7% | 2.4% | 2.4% |
| 사실 왜곡 | 2.2% | 2.2% | 2.2% |
| 입력 토큰 평균 | 3,555 | 3,590 | 3,590 |

- **LLM에 들어간 매뉴얼 컨텍스트가 93문항 모두 평가 래퍼 실행 중 하나와 같았습니다.** 운영 코드가 평가한 검색 로직을 그대로 재현합니다.
- 실패 문항도 같았습니다(T007, T033 부분, T058, T061, T078, 답변 불가 T090·T093). 자동 판정 차이는 T060 하나로, 래퍼 3회 중에서도 PASS/FAIL이 갈렸던 표현 차이입니다.
- 키워드 검색 시간: 첫 질문 167ms(색인 생성), 이후 확인한 질문은 3~4ms였습니다. 키워드 검색 실패나 청크 누락 로그는 없었습니다.
- 판정: 평가값(94.1%)보다 낮지 않으므로 **배포 진행 가능**으로 봅니다.

확인 중 고친 것: `[RAG_HYBRID]` 로그의 출처 요약이 모든 질문에서 `both=5`로 나왔습니다. 후보 50개 포함 여부로 세는데, 청크가 94개뿐이라 거의 모든 청크가 양쪽 후보에 들어갔기 때문입니다. **선택 개수(5)만큼의 상위 순위** 기준(`vectorOnly / keywordOnly / both / neither`)으로 바꿨습니다. 로그만 바뀌고 검색 결과는 바뀌지 않습니다. 챗봇 테스트 62개가 다시 통과했습니다.

남은 단계: 5(dev에서 켜기 → 운영 백필 → 운영에서 켜기), 6(1~2주 모니터링 후 기본값 hybrid)

**5~6단계 보류 (2026-11-29)**: 프로젝트 종료로 운영 환경(EKS·RDS·Jenkins)이 내려가 있어 배포하지 않았습니다. 코드는 배포 가능한 상태이며 기본값은 `vector`입니다. 다시 운영할 때는 위 2단계의 "운영 실행 순서"를 따릅니다(RDS에 `sql/manual_chunk.sql` 적용 → 배포 → 백필 → `CHATBOT_RETRIEVAL_MODE=hybrid`). 운영 사용자 질문 기준의 효과와 T090 유형(근거 없는 단정)의 증가 여부는 측정하지 못했습니다.
