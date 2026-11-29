# 최종 답변 품질 (운영 ChatService + gpt-4o-mini)

- label: test2-answer-vector
- startedAt: 2026-11-29T09:12:45.972513Z
- vectorStore: chroma http://localhost:18000
- embeddingModel: text-embedding-3-small
- llm: gpt-4o-mini temperature 0.0 (ChatbotConfig 동일)
- manualSha256: c058804f5e61c53337572a62dd2013d97b5b7d024791b0673d6bc0a978414a5f
- datasetVersion: 1.1-test2
- dataset: dataset/questions-test2.json
- javaVersion: 17.0.12
- os: Mac OS X 13.7.8
- parseMs: 13
- boundaryQuestionsOnBaseline: [T002, T024, T049]
- retriever: vector
- finishedAt: 2026-11-29T09:23:24.529140Z

## all

| 설정 | 정확도 | 부분 | 실패 | 핵심정보 누락 | 잘못된 거부 | 근거 기반 정답 | 근거 컨텍스트 포함 | 출처 표기 | 환각 | 올바른 거부 |
|---|---|---|---|---|---|---|---|---|---|---|
| recursive_s500_o100 | 0.851 | 0.0118 | 0.1373 | 0.1209 | 0.0471 | 0.9455 | 0.8706 | 0.7059 | 0.0215 | 0.75 |

## dev

| 설정 | 정확도 | 부분 | 실패 | 핵심정보 누락 | 잘못된 거부 | 근거 기반 정답 | 근거 컨텍스트 포함 | 출처 표기 | 환각 | 올바른 거부 |
|---|---|---|---|---|---|---|---|---|---|---|
| recursive_s500_o100 | null | null | null | null | null | null | null | null | 0.0 | null |

## test

| 설정 | 정확도 | 부분 | 실패 | 핵심정보 누락 | 잘못된 거부 | 근거 기반 정답 | 근거 컨텍스트 포함 | 출처 표기 | 환각 | 올바른 거부 |
|---|---|---|---|---|---|---|---|---|---|---|
| recursive_s500_o100 | null | null | null | null | null | null | null | null | 0.0 | null |

## boundary

| 설정 | 정확도 | 부분 | 실패 | 핵심정보 누락 | 잘못된 거부 | 근거 기반 정답 | 근거 컨텍스트 포함 | 출처 표기 | 환각 | 올바른 거부 |
|---|---|---|---|---|---|---|---|---|---|---|
| recursive_s500_o100 | 1.0 | 0.0 | 0.0 | 0.0 | 0.0 | 1.0 | 1.0 | 0.8889 | 0.0 | null |

## 응답 시간·토큰

| 설정 | 반복 | cold 첫 질문 ms | warm n | 평균 | 중앙값 | P95 | 임베딩 중앙값 | 검색 중앙값 | LLM 중앙값 | LLM P95 | 입력 토큰 평균 | 출력 토큰 합 | 판정 일치율 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| recursive_s500_o100 | 3 | 6901 | 278 | 2236.3597 | 2147 | 3379 | 288 | 273 | 1514 | 2731 | 3554.7957 | 13161 | 0.9892 |
