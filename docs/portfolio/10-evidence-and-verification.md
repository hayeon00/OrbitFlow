# 10. 근거 파일 · 커밋 이력 · 확인 필요 사항

> 분석 기준 시점: 2026-11-25, `main` (`c72ec14a`). 민감 정보(비밀번호·API 키·이메일)는 포함하지 않았습니다.

---

## 1. 기여 범위 확인 (git 작성자 기준)

| 경로 | 전체 커밋 | 본인(`hayeon00`+`hayeon`) | 팀원 커밋 내용 |
|---|---:|---:|---|
| `attendance/` | 119 | 96 | 결재 승인 시 휴가 일자 분리·공휴일 제외(`60880b84` Choi Min Hyeok), 신규 사원 연차 이벤트 분리(`847c7f7d` seunga03), 예외 규칙 사원 검색 API를 employee 도메인으로 이동(`e08c31eb` seunga03), 휴가·외근·출장 근무일 검증(`48e0d593` Minhyeok Choi), 패키지 구조 리팩터링(`1c70b7b7`·`e1b7000f` Choi Min Hyeok) |
| `chatbot/` | 32 | 27 | 패키지 이동·병합 등 |
| 결재 연동 (`ApprovalEventTxService` 등) | — | 일부 | 결재 도메인은 팀원 소유. 본인은 근태·연차 연동 지점만 수정(`a68263bb`, `fd75627f`, `385e4be1`) |

> 포트폴리오에서는 위 팀원 구현을 본인 성과로 쓰지 않았습니다.

## 2. 팀 프로젝트 기간 주요 커밋 (본인)

| 날짜 | 커밋 | 내용 |
|---|---|---|
| 2025-12-16 | `9ff6712e` `4bc1b2f9` | 근태 엔티티, 예외 규칙 CRUD |
| 2025-12-17 | `83e8c633` `8b840878` | 출퇴근 등록·조회, 결근 처리 스케줄러 |
| 2025-12-19~22 | `744bbe84` `21e59616` | 관리자 대시보드 |
| 2025-12-20 | `2a042abb` | 사원별 예외 규칙 우선 적용 |
| 2025-12-21~24 | `4fa20049` `3f1e9569` `fd592194` | 월별/일별 근태 조회, 페이지네이션, 기간 조회 |
| 2025-12-27 ~ 2026-01-15 | `f0e4082c` `5c619765` `6d2fd894` `5bac32b4` | 연차 부여 로직(회계연도 일괄) |
| 2025-12-31 | `633ce6d3` `7019408f` | 챗봇 매뉴얼 업로드·답변 1차 |
| 2026-01-03 | `1b9e8cdd` | 매뉴얼 카테고리 관리 |
| 2026-01-07 | `30d5d3fd` | 챗봇 대화 이력 저장 |
| 2026-01-09 | `a68263bb` | 출장·외근·휴가 최종 승인 시 근무상태 변경 |
| 2026-01-11 | `f4117909` `6075c22b` | 매뉴얼 S3 연결, 근태 정정 알림 |
| 2026-01-13 | `74ac4374` | 예외 규칙 중복 추가 수정(애플리케이션 검사) |
| 2026-01-15 | `1aca9b90` `6711297f` `77824ea5` | 회사 범위 매뉴얼 검색, 활성/비활성, Chroma 설정(벡터 삭제 경로 포함) |

## 3. 프로젝트 종료 후 커밋 (전부 본인)

| 날짜 | 커밋 | 요약 | 핵심 파일 |
|---|---|---|---|
| 2026-09-09 | `ddf331f7` | 출근 동시성·멱등성 | `CommuteRepository.insertCheckInIgnoreDuplicate`, `TimeProvider` |
| 2026-09-10 | `cb159c0c` | 출퇴근 기준 시간·상태 일관성 | `CommuteService` |
| 2026-10-01 | `16233b2a` | RAG 근거성 프롬프트 | `ChatService` |
| 2026-10-12 | `d4676e9f` | 예외 규칙 기간 중복·동시 등록 방지 | `AttendanceRuleService.findEmployeeForRuleUpdate`, `EmployeeRuleRepository.findOverlappingRulesForUpdate` |
| 2026-10-13 | `12ba394b` `3af8a00b` `c57fd43f` | 기본 규칙 검증·이벤트·유니크 | `AttendanceRule` (`uk_attendance_rule_company`) |
| 2026-11-23 | `385e4be1` | 연차 재설계·정합성, RAG 평가·수명주기, 테스트 | `LeaveBalanceRepository.addGrantedDaysAtomically`, `LeaveGrant`(`uk_leave_grant_event`), `LeaveGrantLockRepository`, `LeaveUsageAllocationService`, `ChromaVectorServiceImpl`, `ManualContextBuilder`, `SecurityConfig`, `k8s/infra/chromadb.yaml` |
| 2026-11-25 | `b6a217c8` | 연차 책임 분리·판정 통합·누락 버그 | `service/accrual/*`, `DailyAttendanceClassifier` |
| 2026-11-25 | `41dc89bc` | 80% 미만 월별 개근 연차 | `LeaveGrantTypes.BELOW_80_MONTHLY`, `RegularLeaveAccrualService` |
| 2026-11-25 | `86cac0d6` `c72ec14a` | ShedLock | `LeaveScheduler`, `SchedulerLockConfig`, `sql/shedlock.sql` |

## 4. 근거 파일

| 주제 | 파일 |
|---|---|
| 출근 멱등성 | `attendance/commute/repository/CommuteRepository.java`, `…/service/CommuteService.java`, 테스트 `CommuteRepositoryIntegrationTest` |
| 예외 규칙 | `attendance/rule/service/AttendanceRuleService.java`, `…/repository/EmployeeRuleRepository.java`, 테스트 `EmployeeRuleRepositoryTest`, `AttendanceRuleServiceTest`, `AttendanceRuleConcurrencyTest` |
| 연차 | `attendance/leave/service/accrual/*`, `LeaveUsageAllocationService`, `LeaveBalanceRepository`, `LeaveGrantLockRepository`, 테스트 `LeaveGrantIntegrationTest` 외 |
| 근태 판정 | `attendance/leave/service/DailyAttendanceClassifier.java` |
| RAG | `chatbot/manual/service/ManualUploadService.java`, `chatbot/chatbot/service/ChatService.java`, `ManualContextBuilder.java`, `global/config/ChatbotConfig.java` |
| RAG 평가 | `src/test/java/…/chatbot/eval/ManualRagEvaluationTest.java`, `src/test/resources/rag-eval/`, `docs/chatbot/eval-results/`, `docs/chatbot/rag-quality-report.md` |
| DB 제약 | `sql/create.sql` (`uk_att_date`, `uk_attendance_rule_company`, `uk_leave_grant_event`, `uk_employee_year`, `uk_leave_alloc_record_grant`) |
| 배포 | `k8s/app/app-deploy.yaml`(replicas 2), `k8s/app/orbitflow-hpa.yaml`(2~6), `Jenkinsfile` |

## 5. 기존 문서와 실제 코드의 차이

| 기존 기록 (노션·README) | 실제 | 포트폴리오 처리 |
|---|---|---|
| "Groundedness 개선" | Groundedness 점수는 측정하지 않음. 키워드 판정 기반 "근거 없는 답변 1→0", "답변 불가 12/13→13/13", "출처 0/42→44/45" | 측정한 지표로 바꿔 표기 |
| "답변 출처 표시 0 → 44/45" | 정확히는 **0/42 → 44/45**(분모 = 거절이 아닌 답변 수) | 분모 명시 |
| "연차 부여 로직 설계" (팀 프로젝트 담당 기능) | 프로젝트 기간은 **회계연도 일괄 부여**. 입사일 기준·출근율 80%·월별 개근 로직은 2026-11 개인 개선 | 시기 분리 |
| README "연차 자동 산정 (입사일 기준)" | 프로젝트 종료 시점에는 신규 입사자 비례 부여만 입사일 기준이고 정기 부여는 회계연도 기준 | 차이 기록 |
| "향후 DB 기반 질의 및 Hybrid RAG 구조 설계" | 관련 코드·설계 문서 없음 | "계획"으로만 표기 **[확인 필요]** |
| "사원별 예외 규칙 동시 등록 방지" | 구현(사원 행 락)은 있으나 **동시 등록 테스트는 없음** | 순차 테스트만 근거로 표기 |
| 노션 API 표의 출근 설명 "동시 요청 시 1회만 처리" | 출근 중복 요청은 오류 없이 기존 기록 반환(멱등), 퇴근 중복 요청은 오류 | 08 문서·CSV는 수정, **노션 표는 미반영** |
| 노션 "프로젝트 이후 개선" — 근태 규칙 2026.10 | 회사 기본 규칙 유니크(`c57fd43f`)도 같은 시기 | 07에 포함 |
| 보고서 "결정적 테스트 2건 → 23건" | 현재 챗봇·보안 결정적 테스트 22건 + Chroma 통합 1건 = 23 | 일치 |

## 6. 이번 분석에서 새로 확인한 사항
1. **이른 출근 거부** — `CommuteService.checkIn`의 `currentTime.isBefore(startTime)` 검증(2026-11-23 추가). 팀 프로젝트 시점에는 허용. 의도 확인 필요.
2. **테스트 17건 실패** (원인 분류는 [05](05-test-strategy.md#2-실행-결과-2026-11-25)). `CommuteServiceHalfDayTest`·`FullDayWorkEventTest`는 추가된 커밋(`385e4be1`) 시점부터 실패.
3. **출퇴근 동시성 테스트가 개발 DB에 직접 기록하는 구조** — 실행 시 로컬 개발 DB에 출근 기록이 생길 수 있음.
4. `LeaveGrantIntegrationTest`는 이번에 처음으로 Docker 환경에서 실행됨(이전 세션에서는 Docker 미기동으로 미실행).

## 7. [확인 필요] 목록 — 본인이 확인·작성할 것

| # | 항목 | 이유 |
|---|---|---|
| 1 | 이른 출근 거부가 의도된 정책인지 | 코드만으로 판단 불가, 사용자 영향 큼 |
| 2 | 회계연도 → 입사일 기준으로 바꾼 동기 | 커밋 메시지·문서에 없음 |
| 3 | 개인 개선을 시작한 계기, 기술 선택 당시 검토한 대안 | 기록 없음 — 회고·면접 답변용으로 본인 문장 필요 |
| 4 | 운영 환경에서 실제 중복 출근·중복 지급이 관측됐는지 | 관측 기록 없음 — 없다면 "잠재 위험 사전 식별"로 표현 |
| 5 | 운영 Chroma 영속성 설정 배포 여부, 서비스 운영 여부 | 레포 매니페스트만 확인 가능 |
| 6 | ShedLock `shedlock` 테이블 운영 DB 적용 여부 | 미확인 |
| 7 | Hybrid RAG·DB 기반 질의 설계 문서 존재 여부 | 없으면 "향후 계획"으로만 |
| 8 | 시연 영상·화면 정의서 링크 최신 여부 | 노션 기존 링크 사용 |
