# 현재 RAG 및 청킹 구현 분석

분석 기준: 커밋 `c72ec14a`, LangChain4j 0.35.0(`langchain4j`, `langchain4j-chroma` 소스 jar 직접 확인), Chroma 0.4.x
표기: **[사실]** = 코드에서 확인한 내용, **[의견]** = 분석자의 판단이나 개선 가능성

경로 약어: `B` = `src/main/java/com/finalproj/orbitflow/`

---

## 1. 처리 흐름

```
[관리자 업로드]                                    [사원 질문]
ManualController.upload                           ChatController (/api/auth/chatbot/...)
  └ ManualUploadService.uploadAndIndexingManual     └ ChatService.answer → doAnswer
      1. 확장자 검사 (.txt .pdf .doc)                    1. EmbeddingModel.embed(question)
      2. parseAndSplit                                   2. DB: 활성 매뉴얼 목록(회사·카테고리)
         - PDF: ApachePdfBoxDocumentParser               3. Chroma 검색 (필터 + 후보 50개)
         - TXT: TextDocumentParser                       4. DB 활성 파일로 재필터
         - DOC: Apache POI WordExtractor                 5. 동일 텍스트 제거 후 상위 5개
         - DocumentSplitters.recursive(500, 100)         6. 인접 청크(index ±1) 추가 조회
      3. FileService.upload (S3/로컬)                    7. 문서별 블록 조립 [문서 N]
      4. indexSegments                                   8. gpt-4o-mini (system/user 분리)
         - metadata: company_id, category_id, file_id    9. "근거: [문서 N]" 검증 → 출처
         - embedAll → EmbeddingStore.addAll
      5. ManualMetadata 저장 (isActive = true)
```

**[사실]** 메타데이터(DB)를 마지막에 저장하므로 임베딩 중 실패하면 검색 허용 목록에 들어가지 않습니다. 실패 시 벡터와 원본 파일을 지우는 보상 처리가 있습니다(`ManualUploadService` 141~154행).

## 2. 설정값 요약

| 항목 | 값 | 위치 | 구분 |
|---|---|---|---|
| 청킹 알고리즘 | LangChain4j `DocumentSplitters.recursive` (문단 → 줄 → 문장 → 단어 계층 분할) | `ManualUploadService.parseAndSplit` 196행 | [사실] |
| Chunk Size | 500 | 같은 위치 | [사실] |
| Chunk Overlap | 최대 100 | 같은 위치 | [사실] |
| 크기 단위 | 문자 수(`String.length()`, UTF-16 code unit). 토크나이저 미지정 | `HierarchicalDocumentSplitter.estimateSize` | [사실] |
| 청크 메타데이터 | `index`(splitter 자동, 0부터), `company_id`, `category_id`, `file_id` (모두 문자열) | `indexSegments` 200~208행, `HierarchicalDocumentSplitter.createSegment` | [사실] |
| 임베딩 모델 | OpenAI `text-embedding-3-small` (1536차원), timeout 20s, 재시도 2회 | `B/global/config/ChatbotConfig.embeddingModel` | [사실] |
| 벡터 DB | Chroma, 컬렉션 `orbitflow_manuals`, HNSW `cosine` 공간 | `ChatbotConfig.embeddingStore`, `CreateCollectionRequest`(`hnsw:space=cosine`) | [사실] |
| 유사도 점수 | `score = 1 − cosine_distance / 2` (= (1 + cos)/2, 범위 0~1) | `ChromaEmbeddingStore.distanceToScore` | [사실] |
| 검색 후보 수 | 50 (`SEARCH_CANDIDATES`) | `ChatService` 73행 | [사실] |
| Top-K (LLM 전달) | 5 (`CONTEXT_TOP_K`), 동일 텍스트 제거 후 | `ChatService` 74행, `ManualContextBuilder.selectTopDistinct` | [사실] |
| 최소 유사도 점수 | 0.0 (사실상 필터 없음) | `ChatService.doAnswer` 276행 | [사실] |
| 검색 필터 | `company_id` AND (`category_id`) AND (`file_id` IN 활성 파일) | `ChatService.doAnswer` 257~266행 | [사실] |
| 인접 청크 확장 | 선택 청크마다 같은 파일의 index ±1 (이미 선택된 청크 제외) | `ManualContextBuilder.neighborKeys`, `ChatService.fetchNeighbors` | [사실] |
| LLM | `gpt-4o-mini`, temperature 0.0, timeout 30s, 재시도 2회 | `ChatbotConfig.chatLanguageModel` | [사실] |
| 대화 이력 | LLM에 전달하지 않음(질문 단위 독립) | `ChatService.sendMessage` | [사실] |

## 3. 청킹 알고리즘 상세

### 3.1 동작 방식 [사실]

`recursive(500, 100)`은 다음 계층을 만듭니다.

```
DocumentByParagraphSplitter  분할: 빈 줄(\s*\R\s*\R\s*)   결합 구분자 "\n\n"
 └ DocumentByLineSplitter     분할: 줄바꿈(\s*\R\s*)      결합 구분자 "\n"
    └ DocumentBySentenceSplitter  분할: OpenNLP 문장 모델(영어 모델)
       └ DocumentByWordSplitter   분할: 공백(\s+)          결합 구분자 " "
```

1. 문서를 문단으로 나누고, 500자를 넘지 않는 한 문단을 이어 붙여 한 청크를 만듭니다.
2. 다음 문단이 들어가지 않으면 현재 청크를 확정합니다. 확정한 청크의 **마지막 문장들**을 100자 이내로 모아 다음 청크의 시작(overlap)으로 씁니다.
3. 문단 하나가 500자를 넘으면 줄 단위 하위 분할기로 넘기고, 줄도 넘으면 문장, 문장도 넘으면 단어 단위로 내려갑니다.

### 3.2 Overlap의 실제 의미 [사실]

- Overlap은 "최대 100자"이며 문장 단위로만 만들어집니다(`overlapFrom`). 마지막 문장 하나가 100자를 넘으면 overlap은 **빈 문자열**이 됩니다.
- 문장 분할은 OpenNLP 영어 문장 모델을 씁니다. 마침표가 없는 한국어 표 행, 목록 항목, 제목은 문장 경계로 인식되지 않을 수 있어, 실제 overlap 크기는 문서 형태에 따라 0~100자 사이에서 달라집니다. 실제 비율은 Baseline 측정(05 문서)에서 계측합니다.

### 3.3 구조 보존 여부 [사실 + 의견]

| 구조 | 보존 여부 | 근거 |
|---|---|---|
| 문단 | 문단 경계를 우선 분할 지점으로 사용 | [사실] 문단 splitter가 최상위 |
| 제목 | 제목을 별도 단위로 인식하지 않음. 제목 줄이 앞 청크 끝에 붙거나, 본문과 다른 청크로 떨어질 수 있음 | [사실] Markdown/제목 인식 로직 없음 |
| 표 | 표 전체가 하나의 문단(빈 줄 없음)이면 500자 이내일 때만 통째로 유지. 넘으면 줄(행) 단위로 나뉘며 머리글 행이 첫 청크에만 남음 | [사실] Line splitter 동작 |
| 목록 | 빈 줄 없이 이어진 목록은 한 문단으로 취급 | [사실] |
| 섹션 경로 | 청크에 "몇 장 몇 절" 정보가 메타데이터로 남지 않음 | [사실] 메타데이터 4개뿐 |

**[의견]** 표가 행 단위로 쪼개지면 뒤쪽 청크에는 열 이름이 없어서 "15일"이 무엇의 15일인지 임베딩과 LLM 모두 알기 어렵습니다. 인접 청크 확장(index ±1)이 이를 일부 보완하지만 표가 3개 청크 이상으로 나뉘면 머리글이 빠질 수 있습니다.

## 4. 검색 결과 후처리 [사실]

1. Chroma 메타데이터 필터로 후보 50개를 가져옵니다(`minScore` 0.0).
2. DB의 활성 파일 목록으로 다시 거릅니다(벡터 DB와 DB가 어긋나도 비활성 문서 배제).
3. `selectTopDistinct`: 점수 순서를 지키면서 공백 정규화 후 텍스트가 같은 청크를 빼고 상위 5개를 고릅니다.
4. `fetchNeighbors`: 선택된 5개 청크 각각의 index−1, index+1 청크를 필터 검색 한 번으로 가져옵니다(최대 10개 추가). 실패해도 답변은 계속합니다.
5. `ManualContextBuilder.build`: 선택 + 인접 청크를 파일별로 묶고, 파일 안에서는 index 순서로 정렬합니다. 파일 순서는 그 파일의 최고 점수 청크 순위를 따릅니다.
6. `render`: `[문서 N] 파일명 | 등록일` 머리말을 붙이고, index가 연속되지 않는 곳에 `(중략)`을 넣습니다.

## 5. LLM 전달 방식 [사실]

- system 메시지: 규칙 14개와 답변 형식(근거 줄 `근거: [문서 1], [문서 2]`)을 담은 고정 프롬프트(`ChatService.SYSTEM_PROMPT`).
- user 메시지: `[매뉴얼 내용]` + 조립한 컨텍스트 + `[사용자 질문]` + 질문.
- 후처리: `finalizeAnswer`가 근거 줄과 본문 안의 `[문서 N]` 표기를 지우고, 실제 컨텍스트에 있던 문서 번호만 파일명으로 바꿔 "출처:"를 붙입니다. 답변이 거절 문장과 같으면 출처 없이 거절 문장만 반환합니다.

## 6. 장점과 잠재 문제

### 6.1 장점

- **[사실]** 문단 → 줄 → 문장 → 단어 순으로 내려가므로 문단 경계를 최대한 지키면서 크기 상한을 보장합니다.
- **[사실]** 인접 청크 확장이 고정 길이 분할의 문맥 손실을 검색 후 단계에서 보완합니다. 청크 크기를 키우지 않고도 LLM이 앞뒤 문맥을 받습니다.
- **[사실]** 회사·카테고리·활성 파일 필터를 Chroma 검색 조건과 DB 재검증 두 번 적용해 다른 회사나 비활성 문서가 섞이지 않습니다.
- **[의견]** 500자는 한국어 기준 한두 문단 분량이라 한 청크가 한 주제를 담기 쉽고, 임베딩 비용도 작습니다.

### 6.2 잠재 문제

| 번호 | 문제 | 구분 | 검증 방법 |
|---|---|---|---|
| P1 | 크기 단위가 문자 수라서 한국어와 영어의 실제 정보량이 다르게 잘립니다. 한국어 500자는 토큰으로 약 300~500개입니다. | [사실]+[의견] | 청크 길이 분포 측정 |
| P2 | Overlap이 문장 경계 기반이라 한국어 표·목록에서는 0이 될 수 있습니다. 설정상 100자여도 실제로는 겹침이 없을 수 있습니다. | [사실] | 인접 청크 실측 중복률 |
| P3 | 제목이 본문과 분리되거나 앞 섹션 청크 끝에 붙으면, 청크만 보고는 어느 기능 설명인지 알 수 없습니다. 비슷한 표현이 여러 장에 나오는 매뉴얼(예: "사용 기한", "자동 반려")에서 혼동을 부를 수 있습니다. | [의견] | 의미 질문·유사 기능 질문 검색 성공률 |
| P4 | 표가 500자를 넘으면 행 단위로 잘려 머리글이 사라집니다. | [사실] | 표 질문의 검색·답변 결과 |
| P5 | `minScore` 0.0이라 관련 없는 질문에도 항상 청크 5개가 LLM에 들어갑니다. 거절 판단은 전적으로 LLM에 맡겨집니다. | [사실] | 답변 불가 질문의 거절률 |
| P6 | 인접 청크 확장이 들어가므로 "검색 Top-K"와 "LLM이 실제로 받은 근거"가 다릅니다. 검색 지표만으로 답변 품질을 판단하면 안 됩니다. | [의견] | 검색 지표와 컨텍스트 포함률을 따로 측정 |
| P7 | PDF는 PDFBox가 표를 공백으로 이어진 텍스트로 추출하므로 표 구조가 사라질 수 있습니다. | [의견] | 파싱 검증(02 문서) |

## 7. 실험 설계에 주는 함의 [의견]

- 크기 단위가 문자이므로 실험 범위도 문자 수로 정합니다.
- Overlap은 "설정값"과 "실측값"을 함께 기록해야 합니다(P2).
- 검색 지표는 두 단계로 나눠 측정합니다. (1) 벡터 검색 순위 Top-K, (2) 인접 확장 후 실제 LLM 컨텍스트.
- 구조 기반 청킹(제목 단위로 먼저 나누고 섹션 경로를 청크 앞에 붙이는 방식)을 비교 후보에 넣어 P3·P4를 검증합니다.
