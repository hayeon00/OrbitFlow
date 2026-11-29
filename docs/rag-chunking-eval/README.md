# RAG 청킹 평가: 실행 방법과 환경 설정

OrbitFlow 사용자 매뉴얼 기반 챗봇 청킹 평가의 결과물과 재실행 방법입니다. 결론과 분석은 [03-final-report.md](03-final-report.md), 요약은 [04-portfolio-summary.md](04-portfolio-summary.md)를 보세요.

## 폴더 구성

```
docs/rag-chunking-eval/
├─ manual/                      사용자 매뉴얼(원본 .md), 근거 추적, 정확성 검증
│  └─ formats/                  업로드용 TXT(원본과 동일), 파싱 비교용 PDF·DOC·HTML
├─ dataset/questions.json       67문항 (정답·근거·허용/금지 표현·dev/test)
├─ results/
│  ├─ offline/                  파싱 검증, 청크 품질, 설정별 청크 원문
│  ├─ online/final/             검색 단계(18개 설정)
│  ├─ online/final-answer-*/    답변 단계(답변 전문·프롬프트·검색 결과)
│  ├─ human-review.json         사람 확인 기록
│  ├─ final-comparison.md       자동·사람 판정 비교, 최종 판정
│  └─ charts/                   SVG 그래프
├─ tools/                       md→html 변환, 데이터셋 검증, 최종 집계 스크립트
├─ 01-rag-pipeline-analysis.md
├─ 02-test-plan.md
├─ 03-final-report.md
└─ 04-portfolio-summary.md
```

테스트 코드: `src/test/java/com/finalproj/orbitflow/chatbot/eval/chunking/`

| 클래스 | 역할 | 비용 |
|---|---|---|
| `ManualFactConsistencyTest` | 매뉴얼 수치·표와 코드 대조. **기본 빌드에서 항상 실행** | 0 |
| `ChunkingOfflineEvaluationTest` | 파싱 검증, 운영 경로 청크 재현, 설정별 청크 품질 | 0 |
| `ChunkingOnlineEvaluationTest` | 검색 단계(임베딩) / 답변 단계(임베딩 + LLM) | 발생 |
| `ChunkingStrategies` | recursive / fixed / structure 청킹 전략 | — |
| `EvalDataset` | 데이터셋 로더와 답변 판정 규칙(고정) | — |
| `HybridSearch` | BM25(문자 2-gram), RRF, 운영 ChatService 앞에 끼우는 하이브리드 저장소 래퍼 | — |
| `HybridSearchTest` | 하이브리드 부품 동작 확인. **기본 빌드에서 실행** | 0 |

## 사전 준비

- Java 17, Python 3(표준 라이브러리만 사용)
- OpenAI API 키: 환경 변수 `OPENAI_API_KEY` 또는 프로젝트 루트 `.env`
- 온라인 단계용 Chroma 0.4.21. 이미지의 기본 시작 스크립트가 NumPy 2를 설치하다 실패하므로 서버를 직접 실행합니다.

```bash
docker run -d --name of-chroma-chunkeval -p 18000:8000 chromadb/chroma:0.4.21 uvicorn chromadb.app:app --host 0.0.0.0 --port 8000
```

```bash
curl -s http://localhost:18000/api/v1/heartbeat
```

## 실행

Gradle은 환경 변수를 입력으로 추적하지 않으므로, 다시 실행할 때는 `cleanTest`를 붙여야 테스트가 건너뛰어지지 않습니다.

매뉴얼-코드 대조:

```bash
sh ./gradlew cleanTest test --tests '*ManualFactConsistencyTest*'
```

오프라인 평가(비용 없음):

```bash
RAG_CHUNK_EVAL=offline sh ./gradlew cleanTest test --tests '*ChunkingOfflineEvaluationTest*'
```

검색 단계(임베딩만, 18개 설정 약 $0.01):

```bash
RAG_CHUNK_EVAL=online RAG_CHUNK_PHASE=retrieval RAG_CHUNK_LABEL=final sh ./gradlew cleanTest test --tests '*ChunkingOnlineEvaluationTest*'
```

답변 단계 Baseline 3회(약 $0.12):

```bash
RAG_CHUNK_EVAL=online RAG_CHUNK_PHASE=answer RAG_CHUNK_ANSWER_CONFIGS=recursive_s500_o100 RAG_CHUNK_REPEATS=3 RAG_CHUNK_LABEL=final-answer-baseline sh ./gradlew cleanTest test --tests '*ChunkingOnlineEvaluationTest*'
```

답변 단계 후보(설정당 1회 약 $0.06):

```bash
RAG_CHUNK_EVAL=online RAG_CHUNK_PHASE=answer RAG_CHUNK_ANSWER_CONFIGS=recursive_s1000_o0,recursive_s1000_o100 RAG_CHUNK_REPEATS=1 RAG_CHUNK_LABEL=final-answer-candidates sh ./gradlew cleanTest test --tests '*ChunkingOnlineEvaluationTest*'
```

하이브리드 검색 비교(05-hybrid-search-plan.md). 검색 단계(비용 약 $0)와 답변 단계 3회(약 $0.12):

```bash
RAG_CHUNK_EVAL=online RAG_CHUNK_PHASE=retrieval RAG_CHUNK_CONFIGS=recursive_s500_o100 RAG_CHUNK_RETRIEVERS=vector,bm25,hybrid_rrf RAG_CHUNK_LABEL=hybrid-retrieval sh ./gradlew cleanTest test --tests '*ChunkingOnlineEvaluationTest*'
```

```bash
RAG_CHUNK_EVAL=online RAG_CHUNK_PHASE=answer RAG_CHUNK_ANSWER_CONFIGS=recursive_s500_o100 RAG_CHUNK_RETRIEVER=hybrid_rrf RAG_CHUNK_REPEATS=3 RAG_CHUNK_LABEL=final-answer-hybrid sh ./gradlew cleanTest test --tests '*ChunkingOnlineEvaluationTest*'
```

확대 test(93문항)로 벡터·하이브리드 비교(각 3회 약 $0.16씩). 검색 단계는 `RAG_CHUNK_PHASE=retrieval RAG_CHUNK_RETRIEVERS=vector,bm25,hybrid_rrf`로 바꿔 실행:

```bash
RAG_CHUNK_EVAL=online RAG_CHUNK_PHASE=answer RAG_CHUNK_DATASET=dataset/questions-test2.json RAG_CHUNK_ANSWER_CONFIGS=recursive_s500_o100 RAG_CHUNK_RETRIEVER=hybrid_rrf RAG_CHUNK_REPEATS=3 RAG_CHUNK_LABEL=test2-answer-hybrid_rrf sh ./gradlew cleanTest test --tests '*ChunkingOnlineEvaluationTest*'
```

```bash
python3 -I docs/rag-chunking-eval/tools/aggregate_test2.py
```

데이터셋 검증(근거 인용이 매뉴얼에 정확히 한 번 나오는지, 경계 질문 산출):

```bash
python3 -I docs/rag-chunking-eval/tools/validate_dataset.py docs/rag-chunking-eval/results/offline/chunks/recursive_s500_o100.json
```

최종 집계와 그래프 재생성:

```bash
python3 -I docs/rag-chunking-eval/tools/aggregate_final.py
```

## 환경 변수

| 변수 | 기본값 | 설명 |
|---|---|---|
| `RAG_CHUNK_EVAL` | — | `offline`, `online`, `all`. 없으면 평가 테스트는 건너뜀 |
| `RAG_CHUNK_PHASE` | `retrieval` | `retrieval` 또는 `answer` |
| `RAG_CHUNK_CONFIGS` | 18개 전체 | 검색 단계 대상(쉼표 구분, 예: `recursive_s500_o100,structure_s800_o100`) |
| `RAG_CHUNK_ANSWER_CONFIGS` | `recursive_s500_o100` | 답변 단계 대상 |
| `RAG_CHUNK_REPEATS` | `1` | 답변 단계 반복 횟수 |
| `RAG_CHUNK_LABEL` | 날짜 | `results/online/<label>/` 폴더 이름 |
| `RAG_EVAL_CHROMA_URL` | `http://localhost:18000` | Chroma 주소 |
| `RAG_CHUNK_DATASET` | `dataset/questions.json` | 질문 파일(`dataset/questions-test2.json` = 확대 test) |
| `RAG_CHUNK_RETRIEVERS` | `vector` | 검색 단계 검색 방식: `vector`, `bm25`, `hybrid_rrf` (쉼표 구분) |
| `RAG_CHUNK_RETRIEVER` | `vector` | 답변 단계 검색 방식: `vector` 또는 `hybrid_rrf` |
| `RAG_CHUNK_ALLOW_INMEMORY` | — | `true`면 Chroma가 없을 때 메모리 저장소 사용(결과에 기록됨) |

## 재현성 장치

- 매뉴얼 SHA-256이 데이터셋에 기록된 값과 다르면 온라인 평가가 실행을 거부합니다. 매뉴얼을 고치면 데이터셋 버전과 해시를 함께 올려야 합니다.
- 임베딩은 `build/rag-chunking/embedding-cache/`에 텍스트 해시로 캐시됩니다. 같은 텍스트는 같은 벡터를 쓰므로 비용만 줄고 결과는 같습니다.
- 설정마다 새 Chroma 컬렉션(`cev_<설정>_<시각>`)을 만들어 이전 실험 데이터와 섞이지 않습니다.
- 판정 규칙(`EvalDataset.judge`)과 후보 선정 규칙(`02-test-plan.md`)은 결과를 보기 전에 고정했습니다. 사람 확인은 `results/human-review.json`에 별도로 기록합니다.
