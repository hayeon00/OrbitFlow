# 05. 테스트 전략 및 검증 과정

> 실행 기록: **2026-11-25**, 로컬 macOS + Docker. 통합 테스트는 Testcontainers가 띄운 일회용 MySQL(8.0 / 8.0.36)에서 실행했고, 개발·운영 DB에는 접속하지 않았습니다.
> 개발 DB에 직접 쓰는 `@SpringBootTest` 2건과 외부 유료 API(OpenAI)가 필요한 RAG 평가는 실행하지 않았습니다.

---

## 1. 테스트 전략

### 목적
근태·연차는 **돈(연차 일수)과 기록(출퇴근)이 걸린 도메인**이라, 기능 동작보다 아래 불변 조건이 깨지지 않는 것을 우선 검증했습니다.

| 불변 조건 | 깨지는 상황 |
|---|---|
| 한 사원의 한 날짜 출근 기록은 1개 | 버튼 연타, 다중 파드 동시 요청 |
| 퇴근 시각은 한 번만 기록 | 동시 퇴근 요청 |
| 같은 직원·유형·발생일의 연차는 1건 | 배치 재실행, 파드별 중복 실행 |
| 발생 이력 합계 = 잔여량 합계 (차감 전) | 동시 갱신 손실, 부분 실패 |
| 같은 사원의 활성 예외 규칙 기간은 겹치지 않음 | 동시 등록, 수정 시 기간 변경 |
| 회사당 기본 근태 규칙 1개 | 회사 생성 이벤트 중복·동시 처리 |
| 비활성·삭제 매뉴얼은 답변 근거가 되지 않음 | 벡터 삭제 실패, 재활성화 |

### 대상 선정 기준
1. 동시성·재실행에 노출된 쓰기 경로(출퇴근, 연차 부여·차감, 규칙 등록)
2. 경계값이 많은 날짜 계산(입사 기념일, 월말, 윤년, 출근율 80%)
3. 외부 시스템과 상태가 갈라질 수 있는 경로(Chroma 벡터 ↔ MySQL 매뉴얼 상태)

### 테스트 계층

| 계층 | 도구 | 무엇을 | 예 |
|---|---|---|---|
| 단위 | JUnit5 + Mockito | 날짜 계산, 판정 규칙, 정책 | `AccrualScheduleTest`, `AnnualLeaveAccrualPolicyTest`, `MonthlyAttendanceServiceTest` |
| DB 통합 | Testcontainers MySQL | 유니크·`ON DUPLICATE KEY`·`FOR UPDATE`·CHECK·롤백 | `LeaveGrantIntegrationTest`, `CommuteRepositoryIntegrationTest`, `EmployeeRuleRepositoryTest` |
| 동시성 | `ExecutorService` + `CountDownLatch`/`CyclicBarrier` | 동시 실행 후 최종 DB 상태 | `LeaveGrantIntegrationTest`(동시 부여), `AttendanceRuleConcurrencyTest` |
| 보안 | Spring Security Test | 인증 경로 | `ChatbotSecurityTest` |
| RAG 평가 | 커스텀 하네스(실제 OpenAI·Chroma) | 61케이스 정답 판정 | `ManualRagEvaluationTest` → [06](06-rag-evaluation.md) |

> **왜 H2가 아니라 MySQL인가:** `ON DUPLICATE KEY UPDATE`, 갭/넥스트키 락, CHECK 제약 동작은 MySQL 고유 동작이라 실제 엔진에서 확인해야 의미가 있습니다.

---

## 2. 실행 결과 (2026-11-25)

| 구분 | 실행 | 통과 | 실패 | 건너뜀 |
|---|---:|---:|---:|---:|
| 근태·연차·규칙·결재연동·챗봇·보안 (실행 범위 전체) | 241 | 222 | 17 | 2 |

**실패 17건 원인 분류** (모두 운영 코드 결함이 아니라 테스트 코드 미갱신 또는 실행 환경 의존)

| 테스트 | 건수 | 원인 | 조치 제안 |
|---|---:|---|---|
| `CommuteServiceHalfDayTest`, `CommuteServiceFullDayWorkEventTest` | 10 | 서비스에 추가된 `EffectiveAttendanceRuleService`를 테스트가 주입하지 않아 NPE. 두 테스트가 추가된 `385e4be1` 시점부터 실패 | 목 추가 |
| 회사 기본 규칙 Service-MySQL 통합 테스트 | 3 | 기대 예외 `IllegalArgumentException` ↔ 현재 `InvalidRequestException`. 검증 동작은 정상 | 기대 타입 갱신 |
| `AttendanceRuleEventIntegrationTest` | 3 | 전체 컨텍스트가 `localhost:8000` Chroma 연결을 요구 | Chroma 빈 목 처리 또는 테스트 프로필 |
| `LeaveGrantIntegrationTest` (80% 미만 케이스) | 1 | 2026-11-25 추가된 "80% 미만 월별 개근 연차" 때문에 잔여량 행이 생기는 것이 정상이 됨. `setUp`이 월별 평가를 모두 PERFECT로 목 처리 | 단언을 `ANNUAL_BELOW80_MONTHLY` 지급 검증으로 갱신 |

**실행하지 않은 테스트**

| 테스트 | 이유 |
|---|---|
| `CommuteConcurrencyTest`, `CommuteCheckOutConcurrencyTest` | `@SpringBootTest` + `dev` 프로필 → 로컬 개발 MySQL에 직접 기록. company 1/employee 1 시드와 현재 시각(출근 시각 이후, 퇴근 시각 이후)에 의존 |
| `ManualRagEvaluationTest` | OpenAI 유료 API 호출 + 외부 전송. 커밋된 결과(2026-11-20)를 근거로 사용 |
| `ChromaVectorServiceIntegrationTest` | `CHROMA_IT_URL` 미설정으로 건너뜀(보고서에 이전 실행 결과 기록) |

---

## 3. 테스트 시나리오

| 테스트 대상 | 목적(불변 조건) | 사전 조건 | 실행 시나리오 | 기대 결과 | 실제 결과 |
|---|---|---|---|---|---|
| 출근 INSERT 멱등성 | 하루 출근 1행 | 빈 테이블 (MySQL) | 같은 회사·사원·날짜로 09:00 ON_TIME, 09:10 LATE 순서로 INSERT | 1행, 09:00·ON_TIME 유지 | 통과 |
| 1회 퇴근 | 퇴근 1회 | 출근 기록 있음 | `updateLeaveAtIfNull` 2회 | 1회차 1행, 2회차 0행, 최초 시각 유지 | 통과 |
| 출근 없는 행 퇴근 | 출근 없이 퇴근 불가 | 휴가 빈 행 | 퇴근 UPDATE | 0행 | 통과 |
| 동시 출근(10스레드) | 하루 출근 1행 | 개발 DB 시드 | 10스레드 동시 `checkIn` | 1행 | **미실행**(환경 의존) |
| 동시 퇴근(10스레드) | 퇴근 1회 | 개발 DB, 출근 기록 | 10스레드 동시 `checkOut` | 성공 1, 실패 9 | **미실행**(환경 의존) |
| 월별 연차 재실행 | 같은 발생일 1건 | 입사 2026-09-01 | 같은 발생일 2회 부여 | 이력 1, 잔여 1일 | 통과 |
| 동시 월별 연차 | 갱신 손실 없음 | 잔여 0일 행 | 2스레드가 서로 다른 발생일 동시 부여 | 이력 2, 2.00일 | 통과 |
| 잔여량 실패 롤백 | 이력·잔여 원자성 | CHECK(total ≤ 1.00) 추가 | 두 번째 발생일 부여 | 예외, 이력도 미저장 | 통과 |
| 직원 단위 격리 | 한 명 실패가 배치 중단 안 함 | 2명, 1명만 CHECK 위반 | 배치 실행 → 제약 제거 → 재실행 | 1명 성공, 재실행 시 복구 | 통과 |
| 정기 연차 15/16일 | 근속별 일수 | 1·3주년, 출근율 80% | 부여 | 15일, 16일 저장 | 통과 |
| 출근율 경계 | 80% 정확 비교 | 소정 200일 | 출근 160 / 159 | ELIGIBLE / BELOW_80 | 통과(단위) |
| 2월 29일 입사 | 평년 기념일 | 2024-02-29 입사 | 2025-02-28 기준 | 2025-02-28을 기념일로 | 통과 |
| 예외 규칙 기간 경계 | 기간 겹침 금지 | 기존 규칙 | 맞닿는 날/다음 날/무기한/자기 제외 | 겹침/아님/겹침/제외 | 통과(11건) |
| 기본 규칙 동시 초기화 | 회사당 1개 | 회사 커밋 | 2스레드 동시 생성 | 1개(한쪽 예외 허용) | 통과 |
| 삭제 매뉴얼 비노출 | 삭제 문서 답변 금지 | 매뉴얼 삭제 | 삭제 후 질문, 재활성화 시도 | 거절, 재활성화 400 | 통과(단위) · 평가 H01~H03 통과 |
| 챗봇 API 인증 | 토큰 없으면 거부 | 보안 설정 | 토큰 없이 질문 호출 / 인증 후 호출 | 4xx이고 서비스 미호출 / 200 + 자기 회사 범위 | 통과 |

---

## 4. 핵심 테스트 상세

### 4-1. `서로_다른_발생일을_동시에_부여해도_잔여량이_정확해야한다` (LeaveGrantIntegrationTest)
- **필요한 이유:** 잔여량 갱신이 "읽고 계산하고 저장"이면 동시 지급 시 한쪽이 사라집니다. 원자적 증가가 실제 MySQL에서 동작하는지 확인해야 합니다.
- **비즈니스 규칙:** 발생 이력 합계 = 누적 부여량 = 잔여량(차감 전)
- **환경:** `@DataJpaTest` + Testcontainers `mysql:8.0`, `ddl-auto=create-drop`. 테스트 클래스는 `@Transactional(NOT_SUPPORTED)` → 각 스레드는 서비스의 `@Transactional`로 **독립 트랜잭션** 실행. 근태 평가 서비스만 `@MockitoBean`, 저장소는 실제.
- **사전 데이터:** 회사 91001, 사원 92001(입사 2026-09-01), `leave_balance` 0일 행 미리 생성(두 트랜잭션이 **같은 기존 행**을 갱신하도록)
- **동시성 구성:** 고정 스레드 풀 2개, `CountDownLatch startGate`로 동시 시작, 목 처리한 개근 평가 안에서 `CyclicBarrier(2)`로 **두 트랜잭션이 평가를 마치고 저장 직전에 맞물리게** 함(대기 15초), 테스트 전체 `@Timeout(60)`
- **입력:** 스레드1 발생일 2026-10-01, 스레드2 2026-11-01
- **Assertion:** JDBC로 직접 조회 — `grant_history` 2건, `total_granted = 2.00`, `remaining_days = 2.00`
- **실제 결과:** 통과 (0.115s)
- **보장 범위:** 서로 다른 발생일 동시 지급 시 잔여량 갱신 손실이 없음
- **한계:** **같은 발생일**의 동시 지급(유니크 제약 경쟁)과 **동시 차감**은 이 테스트가 다루지 않습니다. 2스레드·1회 실행이라 모든 인터리빙을 보장하지 않습니다.

### 4-2. `잔여량_저장에_실패하면_발생이력도_롤백된다`
- **필요한 이유:** 이력은 저장됐는데 잔여량이 안 늘면 "지급된 줄 알지만 쓸 수 없는 연차"가 생깁니다.
- **방식:** 테스트 컨테이너에만 `ALTER TABLE leave_balance ADD CONSTRAINT … CHECK (total_granted <= 1.00)`를 걸어 두 번째 지급의 잔여량 갱신을 **실제 DB 오류로** 실패시킴 → 이력 건수·잔여량이 첫 지급 상태 그대로인지 확인 → `finally`에서 제약 제거
- **보장 범위:** 이력 저장과 잔여량 갱신이 하나의 트랜잭션으로 묶여 있음

### 4-3. `한_직원의_부여가_실패해도_다른_직원은_정상지급되고_재실행으로_복구된다`
- **방식:** 두 직원 중 한 명만 CHECK 위반이 나도록 구성 → 배치 실행 → 실패 직원 0건·정상 직원 1건 확인 → 제약 제거 후 재실행 → 실패 직원 복구, 정상 직원은 중복 없이 1건 유지
- **보장 범위:** 직원 1명 = 트랜잭션 1개 격리 + 재실행 멱등성

### 4-4. `CommuteRepositoryIntegrationTest`
- **환경:** Testcontainers MySQL, 실제 `uk_att_date`
- **핵심 Assertion:** 같은 키로 `insertCheckInIgnoreDuplicate` 2회 → `count = 1`, `commuteAt = 09:00`, `status = ON_TIME` / `updateLeaveAtIfNull` 2회 → 반환값 1, 0
- **한계:** 순차 호출로 **DB 수준 멱등성**을 확인한 것이며, 서비스 계층 동시 호출은 아님

### 4-5. `AttendanceRuleConcurrencyTest.simultaneousInitialization_leavesExactlyOneDefaultRule`
- **환경:** `mysql:8.0.36`, 서비스 실제, 회사는 별도 트랜잭션으로 커밋
- **동시성:** 스레드 2개, `ready`/`start` 래치, 각 스레드가 `TransactionTemplate`으로 회사를 읽고 `createDefaultAttendanceRule` 호출. 유니크 충돌 예외는 허용하고 **결과 개수로만** 판정
- **Assertion:** `isDefault = true` 규칙 1개 · **결과:** 통과
- **한계:** 기본 규칙 동시 생성만 다루며, 사원별 예외 규칙 동시 등록과는 다른 경로입니다.

### 4-6. 동시 출퇴근 10스레드 테스트 (미실행)
- **구성(코드 기준):** 10스레드, `ready`(10)/`start`(1) 래치, 출근은 최종 행 수 1, 퇴근은 성공 1·실패 9 단언
- **실행하지 않은 이유:** `@SpringBootTest`(`dev` 프로필)라 로컬 개발 DB에 실제 기록을 남기고, 회사 1/사원 1 시드와 현재 시각에 따라 결과가 달라집니다.
- **보완:** DB 수준 멱등성은 4-4에서 확인. 서비스 계층 동시성은 Testcontainers로 옮겨 재작성 필요.

---

## 5. 추가 테스트 제안 <a id="추가-테스트-제안"></a>

| 제안 | 검증할 불변 조건 | 이유 |
|---|---|---|
| 같은 발생일 연차 **동시** 지급 (Testcontainers, N스레드) | 이력 1건, 나머지는 유니크 위반으로 롤백, 잔여량 1배 | 재실행 테스트는 순차라 유니크 경쟁을 직접 재현하지 않음 |
| 동시 연차 차감 (같은 직원 2건 승인) | `grant_history.remaining_days` 합 = 부여 - 차감, `leave_balance`와 일치 | 차감 경로 `changeBalance` 갱신 손실 위험(코드 분석) |
| 배치 지급과 차감 동시 실행 | `leave_balance` 합계 정확 | 위와 동일 |
| 예외 규칙 동시 등록 (같은 사원, 겹치는 기간) | 1건만 성공 | 사원 행 락 동작을 직접 확인한 테스트 없음 |
| 출퇴근 동시성 테스트 Testcontainers 이전 + `TimeProvider` 고정 | 출근 1행, 퇴근 1회 | 현재 테스트는 환경 의존 |
| 이른 출근(출근 시각 이전) 정책 테스트 | 정책 결정 후 그 동작 | 2026-11 추가된 "출근 시각 이전 거부"를 검증하는 테스트 없음 **[확인 필요]** |
| ShedLock 통합 테스트 | 같은 락 이름 동시 실행 시 1회 | 코드·DDL만 반영, 실행 검증 없음 |
| 매뉴얼 삭제·활성화 동시 실행 | 최종 상태 DELETE 유지 | 보고서 D-10(낙관적 락 없음) |
