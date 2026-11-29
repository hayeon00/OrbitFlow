# 최종 답변 품질 (운영 ChatService + gpt-4o-mini)

- label: test2-answer-prod_hybrid
- startedAt: 2026-11-29T11:06:43.913220Z
- vectorStore: chroma http://localhost:18000
- embeddingModel: text-embedding-3-small
- llm: gpt-4o-mini temperature 0.0 (ChatbotConfig 동일)
- manualSha256: c058804f5e61c53337572a62dd2013d97b5b7d024791b0673d6bc0a978414a5f
- datasetVersion: 1.1-test2
- dataset: dataset/questions-test2.json
- javaVersion: 17.0.12
- os: Mac OS X 13.7.8
- parseMs: 357
- boundaryQuestionsOnBaseline: [T002, T024, T049]
- retriever: prod_hybrid
- finishedAt: 2026-11-29T11:10:20.413630Z

## all

| 설정 | 정확도 | 부분 | 실패 | 핵심정보 누락 | 잘못된 거부 | 근거 기반 정답 | 근거 컨텍스트 포함 | 출처 표기 | 환각 | 올바른 거부 |
|---|---|---|---|---|---|---|---|---|---|---|
| recursive_s500_o100__prod_hybrid | 0.9176 | 0.0118 | 0.0706 | 0.0708 | 0.0235 | 0.9747 | 0.9412 | 0.7059 | 0.0323 | 0.625 |

## dev

| 설정 | 정확도 | 부분 | 실패 | 핵심정보 누락 | 잘못된 거부 | 근거 기반 정답 | 근거 컨텍스트 포함 | 출처 표기 | 환각 | 올바른 거부 |
|---|---|---|---|---|---|---|---|---|---|---|
| recursive_s500_o100__prod_hybrid | null | null | null | null | null | null | null | null | 0.0 | null |

## test

| 설정 | 정확도 | 부분 | 실패 | 핵심정보 누락 | 잘못된 거부 | 근거 기반 정답 | 근거 컨텍스트 포함 | 출처 표기 | 환각 | 올바른 거부 |
|---|---|---|---|---|---|---|---|---|---|---|
| recursive_s500_o100__prod_hybrid | null | null | null | null | null | null | null | null | 0.0 | null |

## boundary

| 설정 | 정확도 | 부분 | 실패 | 핵심정보 누락 | 잘못된 거부 | 근거 기반 정답 | 근거 컨텍스트 포함 | 출처 표기 | 환각 | 올바른 거부 |
|---|---|---|---|---|---|---|---|---|---|---|
| recursive_s500_o100__prod_hybrid | 1.0 | 0.0 | 0.0 | 0.0 | 0.0 | 1.0 | 1.0 | 0.6667 | 0.0 | null |

## 응답 시간·토큰

| 설정 | 반복 | cold 첫 질문 ms | warm n | 평균 | 중앙값 | P95 | 임베딩 중앙값 | 검색 중앙값 | LLM 중앙값 | LLM P95 | 입력 토큰 평균 | 출력 토큰 합 | 판정 일치율 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| recursive_s500_o100__prod_hybrid | 1 | 6178 | 92 | 2202.587 | 2137 | 3071 | 181 | 311 | 1502 | 2490 | 3590.4731 | 4211 | - |
