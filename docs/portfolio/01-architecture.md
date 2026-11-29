# 01. 기술 스택 및 시스템 아키텍처

> 근거: `build.gradle`, `k8s/`, `Jenkinsfile`, `Dockerfile`, `global/config/ChatbotConfig.java`, `sql/create.sql`

## 1. 기술 스택

### 프로젝트 전체 (팀 공통)

| 영역 | 기술 | 비고 |
|---|---|---|
| Language / Framework | Java 17, Spring Boot 4.0.0, Spring MVC, Thymeleaf | 서버 렌더링 화면 + REST API |
| 보안 | Spring Security, JWT(jjwt 0.11.5) | `/api/admin/**`는 ADMIN·COMPANY_ADMIN |
| 데이터 | Spring Data JPA, QueryDSL 5.0, MySQL 8 | 멀티테넌트: 모든 테이블에 `company_id` |
| 캐시·메시징 | Redis | 실시간 알림(SSE + Redis Pub/Sub) — 팀원 담당 |
| 파일 | AWS S3 (SDK v2) | 첨부·매뉴얼 원본 |
| 인프라 | Docker, Kubernetes(EKS), HPA(2~6 파드), Jenkins, ECR | `k8s/app/orbitflow-hpa.yaml` |
| 모니터링 | Spring Actuator, Micrometer Prometheus, Grafana | |
| 테스트 | JUnit 5, Mockito, Spring Boot Test, Testcontainers(MySQL) | |

### 내가 직접 활용한 기술과 목적

| 기술 | 사용 목적 (해결한 문제) | 위치 |
|---|---|---|
| MySQL 유니크 제약 + `INSERT … ON DUPLICATE KEY UPDATE` | 애플리케이션 조회 없이 **DB 한 문장으로 멱등성·원자적 증가** 보장 (출근 기록, 연차 잔여량) | `CommuteRepository`, `LeaveBalanceRepository` |
| JPA 비관적 락 (`PESSIMISTIC_WRITE`) | 같은 직원에 대한 동시 차감·예외 규칙 등록을 **직원 단위로 직렬화** | `LeaveGrantLockRepository`, `EmployeeRuleRepository`, `AttendanceRuleService` |
| 조건부 UPDATE (`WHERE leave_at IS NULL`) | 퇴근을 **정확히 1회**만 기록 | `CommuteRepository.updateLeaveAtIfNull` |
| Spring `@Scheduled` + ShedLock(JDBC) | 2~6개 파드에서 **연차 배치가 한 번만** 실행되도록 분산 락 | `LeaveScheduler`, `SchedulerLockConfig` |
| `TransactionTemplate`/`REQUIRES_NEW`·서비스 분리 | 배치에서 **직원 1명 = 트랜잭션 1개**로 실패 격리 | `accrual/*BatchService` |
| LangChain4j 0.35 | 문서 파싱·분할·임베딩·벡터 저장소·LLM 호출을 일관된 추상화로 사용 | `ManualUploadService`, `ChatService` |
| Apache PDFBox / POI / TextParser | PDF·DOC·TXT 매뉴얼 파싱 | `ManualUploadService` |
| OpenAI `text-embedding-3-small`, `gpt-4o-mini`(temperature 0) | 임베딩·근거 기반 답변. temperature 0으로 답변 변동 최소화 | `ChatbotConfig` |
| ChromaDB 0.4.21 | 청크 벡터 + 메타데이터(`company_id`, `category_id`, `file_id`, `index`) 필터 검색 | `ChatbotConfig`, `ChromaVectorServiceImpl` |
| Testcontainers MySQL | H2로는 재현되지 않는 **MySQL 고유 동작**(ON DUPLICATE KEY, FOR UPDATE, CHECK) 검증 | 통합 테스트 8개 클래스 |

> 기술 선택의 "당시 검토 과정"은 기록이 없어 **[확인 필요]**. 위 "목적"은 코드와 커밋 메시지에서 확인되는 사용 이유입니다.

---

## 2. 전체 시스템 아키텍처

```mermaid
flowchart TB
  subgraph Client
    B[브라우저\nThymeleaf + JS]
  end
  subgraph EKS["AWS EKS"]
    ING[Ingress] --> SVC[Service]
    SVC --> P1[App Pod 1]
    SVC --> P2[App Pod 2..6 · HPA]
    CH[(ChromaDB 0.4.21\nPVC)]
    RD[(Redis)]
  end
  DB[(MySQL)]
  S3[(AWS S3)]
  OAI[OpenAI API]
  B -->|HTTPS + JWT| ING
  P1 & P2 --> DB
  P1 & P2 --> RD
  P1 & P2 --> CH
  P1 & P2 --> S3
  P1 & P2 --> OAI
  J[Jenkins] -->|build · ECR push · kubectl apply| EKS
```

- 앱은 최소 2개 파드로 실행됩니다(`replicas: 2`, HPA `minReplicas: 2`). 따라서 **같은 `@Scheduled` 배치가 파드 수만큼 동시에 실행**될 수 있고, 같은 사용자의 요청이 서로 다른 파드에서 동시에 처리될 수 있습니다. 근태 개선 작업의 출발점이 된 운영 조건입니다.

---

## 3. 근태 관리 데이터 처리 흐름

### 3-1. 출퇴근

```mermaid
sequenceDiagram
  participant C as CommuteController
  participant S as CommuteService
  participant R as EffectiveAttendanceRuleService
  participant DB as MySQL(attendance)
  C->>S: checkIn(companyId, employeeId)
  S->>R: 오늘 적용 규칙(사원 예외 > 회사 기본)
  S->>S: 승인된 종일 출장·외근이면 거부
  S->>S: 오전반차면 복귀 시각 기준으로 지각 판정
  S->>DB: INSERT ... ON DUPLICATE KEY UPDATE id = id
  Note right of DB: uk_att_date(company_id, employee_id, work_date)\n이미 있으면 아무것도 바꾸지 않음
  S->>DB: 오늘 기록 재조회 → 응답
  C->>S: checkOut()
  S->>S: 퇴근 가능 시각 검증(오후반차 정책 반영)
  S->>DB: UPDATE ... SET leave_at WHERE leave_at IS NULL
  Note right of DB: 갱신 행 0이면 "이미 퇴근"으로 거부
```

### 3-2. 연차 자동 부여 (2026.11 재설계 이후)

```mermaid
flowchart LR
  SCH["LeaveScheduler\n00:20 / 00:25 KST\n@SchedulerLock"] --> MB[MonthlyLeaveAccrualBatchService]
  SCH --> RB[RegularLeaveAccrualBatchService]
  MB -->|직원별 트랜잭션| MS[MonthlyLeaveAccrualService]
  RB -->|직원별 트랜잭션| RS[RegularLeaveAccrualService]
  MS --> MA[MonthlyAttendanceService\n개근 판정]
  RS --> AA[AnnualAttendanceService\n출근율 집계]
  MA & AA --> DC[DailyAttendanceClassifier\n날짜별 판정 공통]
  RS --> POL[AnnualLeaveAccrualPolicy\n80% · 15~25일]
  MS & RS --> W[LeaveGrantWriter]
  W -->|saveAndFlush| GH[(grant_history\nuk_leave_grant_event)]
  W -->|ON DUPLICATE KEY +days| LB[(leave_balance\nuk_employee_year)]
```

### 3-3. 연차 차감 (결재 승인 연동)

```mermaid
sequenceDiagram
  participant A as ApprovalEventTxService(결재, 팀원 영역)
  participant L as LeaveService
  participant U as LeaveUsageAllocationService
  participant DB as MySQL
  A->>L: deduction(employee, days, document, leaveType)
  L->>L: 문서·근태 기록 APPROVED 및 일치 검증
  L->>U: allocateApprovedLeave(recordId)
  U->>DB: SELECT grant_history ... FOR UPDATE (직원 단위)
  U->>U: 만료일 → 발생일 순으로 사용 가능한 발생분에 배분
  U->>DB: grant.deduct / leave_usage_allocation 저장
  U->>DB: leave_balance 연도별 합계 갱신
```

---

## 4. AI 챗봇 RAG 파이프라인

```mermaid
flowchart TB
  subgraph Upload["관리자 업로드 (ManualUploadService)"]
    U1[확장자 검증 txt/pdf/doc] --> U2[파싱\nPDFBox / Text / POI HWPF]
    U2 --> U3["분할 recursive(500자, overlap 100)"]
    U3 --> U4[S3 원본 저장]
    U4 --> U5["청크 메타데이터\ncompany_id, category_id, file_id, index"]
    U5 --> U6[임베딩 text-embedding-3-small → Chroma]
    U6 --> U7["manual_metadata 저장(마지막)\n= 검색 허용 목록에 등록"]
    U6 -. 실패 .-> UX[벡터·S3 보상 삭제]
  end
  subgraph Ask["질문 (ChatService)"]
    Q1[질문 임베딩] --> Q2[DB에서 활성 매뉴얼 file_id 조회]
    Q2 --> Q3["Chroma 검색 후보 50\nfilter: company AND category AND file_id∈활성"]
    Q3 --> Q4[코드에서 활성 file_id 재필터 · 중복 제거 · top-5]
    Q4 --> Q5["인접 청크 ±1 조회 · 문서별 원문 순서\n[문서 N] 파일명 라벨"]
    Q5 --> Q6["gpt-4o-mini (temp 0)\nSystem=규칙, User=매뉴얼+질문"]
    Q6 --> Q7["'근거: [문서 N]'을 실제 컨텍스트와 대조 → 출처 첨부"]
    Q7 --> Q8[chat_message 저장 · meta_json.sources]
  end
```

- 굵은 원칙: **DB의 활성 매뉴얼 목록 = 검색 허용 목록**. 벡터 DB와 RDB가 어긋나도 비활성·삭제 문서가 답변에 쓰이지 않게 하는 이중 필터입니다. (팀 프로젝트 종료 시점(`0d9b39cd`)에 이미 Chroma 검색은 `company_id`·`category_id` 필터, 결과는 코드에서 DB 활성 `file_id`로 재필터하는 구조였습니다. 2026.11(`385e4be1`)에 `file_id` 허용 목록을 Chroma 필터 자체에도 넣었습니다 — [10-evidence](10-evidence-and-verification.md))

---

## 5. 주요 테이블과 제약 조건 (담당 영역)

| 테이블 | 역할 | 정합성 장치 |
|---|---|---|
| `attendance` | 일별 근태 기록 | `uk_att_date (company_id, employee_id, work_date)` |
| `attendance_rule` | 회사 기본 근태 규칙 | `uk_attendance_rule_company (company_id)` — 회사당 1개 |
| `employee_rule` *(엔티티 `EmployeeRule`)* | 사원별 예외 규칙(기간) | 서비스에서 사원 행 잠금 + 기간 중복 조회 `FOR UPDATE` |
| `grant_history` | 연차 발생 이력(원장) | `uk_leave_grant_event (employee_id, grant_type, grant_date)`, `CHECK` 3종 |
| `leave_balance` | 직원·연도별 부여/잔여 합계 | `uk_employee_year (company_id, employee_id, year)`, `CHECK remaining_days >= 0` |
| `leave_usage_allocation` | 어떤 휴가가 어떤 발생분을 썼는지 | `uk_leave_alloc_record_grant`, `CHECK` 배분량 |
| `leave_time_policy` | 회사별 반차 기준 시각 | `uk_leave_time_policy_company` |
| `manual_category` / `manual_metadata` | 매뉴얼 분류 / 매뉴얼 상태(활성·삭제) | `uk_manual_cat_company_name` |
| `chat_conversation` / `chat_message` | 대화방 / 질문·답변(출처 meta_json) | 회사·사원 인덱스 |
| `shedlock` | 스케줄러 분산 락 | PK `name` |

```mermaid
erDiagram
  EMPLOYEE ||--o{ ATTENDANCE : records
  EMPLOYEE ||--o{ EMPLOYEE_RULE : has
  COMPANY ||--|| ATTENDANCE_RULE : default
  EMPLOYEE ||--o{ GRANT_HISTORY : granted
  EMPLOYEE ||--o{ LEAVE_BALANCE : yearly
  GRANT_HISTORY ||--o{ LEAVE_USAGE_ALLOCATION : used_by
  ATTENDANCE_RECORD ||--o{ LEAVE_USAGE_ALLOCATION : consumes
  MANUAL_CATEGORY ||--o{ MANUAL_METADATA : groups
  MANUAL_CATEGORY ||--o{ CHAT_CONVERSATION : scopes
  CHAT_CONVERSATION ||--o{ CHAT_MESSAGE : contains
```

> `attendance_record`(휴가 신청 기록)·`attendance_event`(출장·외근)는 결재 도메인(팀원 담당) 테이블이며, 근태 판정에서 읽기만 합니다.
