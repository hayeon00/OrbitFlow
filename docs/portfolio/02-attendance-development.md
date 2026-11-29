# 02. 근태 관리 개발 과정

> 담당 범위: `attendance/` 패키지 (commute, rule, leave, monthlyhistory, dashboard). 이 경로를 수정한 커밋 119건 중 96건이 본인 계정(`hayeon00` 92, `hayeon` 4)이며, 팀 프로젝트 종료 후 커밋은 전부 본인입니다.
> 결재 승인 시 휴가 일자 분리·공휴일 제외(`60880b84`, 팀원), 신규 사원 연차 이벤트 분리(`847c7f7d`, 팀원)는 팀원 구현입니다.

---

## 1. 도메인 구성과 책임

| 하위 도메인 | 책임 | 핵심 비즈니스 로직 | 일반 기능 |
|---|---|---|---|
| commute | 출근·퇴근·자리비움 기록 | 적용 규칙 결정, 지각 판정, 반차·출장·외근 반영, 멱등 출근, 1회 퇴근 | 오늘 근태, 사원 근무 상태 조회 |
| rule | 회사 기본 규칙·사원별 예외 규칙·반차 시간 정책 | 예외 규칙 **기간 중복 금지**, 회사당 기본 규칙 1개, 예외 > 기본 우선 적용 | 규칙 CRUD |
| leave | 연차 발생·차감·조회 | **입사일 기준 자동 부여**, 개근·출근율 판정, 중복 지급 방지, 만료일 순 차감 | 연차 요약·내역 |
| monthlyhistory | 월별 근태 내역 | 기간 내 총 근무시간·지각·결근 집계 | 페이지네이션 조회 |
| dashboard | 관리자 근태 현황·정정 | 정정 기록은 자동 동기화에서 보호, 정정 시 사원 알림 | 금일 요약, 전사 목록 |

---

## 2. 출퇴근

### 2-1. 배경과 요구사항
- 사원은 하루에 한 번 출근·퇴근을 기록하고, 근무 규칙(출근 시각)에 따라 정상/지각이 판정되어야 합니다.
- 사원마다 근무 시간이 다를 수 있으므로 **사원별 예외 규칙이 회사 기본 규칙보다 우선**합니다(`2a042abb`, 2025-12-20).
- 결재로 승인된 반차·출장·외근은 출퇴근 판정에 반영되어야 합니다.

### 2-2. 비즈니스 규칙 (현재 코드 기준)

| 규칙 | 구현 |
|---|---|
| 적용 규칙 = 해당 날짜에 유효한 사원 예외 규칙, 없으면 회사 기본 규칙 | `EffectiveAttendanceRuleService.resolve` |
| 지각 = 출근 시각 > 적용 출근 시각 (초 단위) | `CommuteService.determineAttendanceStatus` |
| 승인된 **오전반차**는 회사 반차 정책의 복귀 시각 기준으로 지각 판정 | `LeaveTimePolicyService` |
| 승인된 **오후반차**는 회사 반차 정책의 퇴근 시각부터 퇴근 가능 | `checkOut` |
| 승인된 종일 출장·외근 날은 출근·퇴근 버튼 사용 불가 | `validateNotOnApprovedOutsideWork` |
| 출근 시각 이전 출근 거부 | `checkIn` — **[확인 필요]** 아래 3-5 참고 |
| 평일 출근 기록이 없으면 다음 날 00:01 배치가 결근(ABSENT) 행 생성 | `AttendanceScheduler.processAbsence` (팀 프로젝트 기간 `8b840878`) |

### 2-3. 설계 시 고려 사항과 구현 (개선 전 → 후)

| | 팀 프로젝트 종료 시점 (`0d9b39cd`) | 개선 후 (`ddf331f7` 2026-09, `385e4be1` 2026-11) |
|---|---|---|
| 출근 | `findToday()`로 조회 → 있으면 예외, 없으면 `save()` | `INSERT … ON DUPLICATE KEY UPDATE id = id` 한 문장. 이미 있으면 기존 행 유지 후 재조회해 반환 |
| 퇴근 | 엔티티 조회 후 `recordLeave()` | `UPDATE … SET leave_at = :now WHERE … AND commute_at IS NOT NULL AND leave_at IS NULL` → 갱신 0행이면 거부 |
| 현재 시각 | `LocalDate.now()` 직접 호출 | `TimeProvider` 주입 → 시각을 고정한 단위 테스트 가능 |

- **설계 근거(코드로 확인):** 유니크 키 `uk_att_date (company_id, employee_id, work_date)`가 처음부터 존재했으므로, 애플리케이션 조회 대신 **DB 제약을 판정 기준**으로 삼으면 파드가 여러 개여도 중복 행이 생길 수 없습니다.
- 사후 분석에서 고려할 수 있는 대안: 사원 행 비관적 락, Redis 분산 락. 유니크 키가 이미 있어 추가 락 없이 한 문장으로 끝나는 방식이 가장 단순합니다. (당시 비교 검토 기록은 없음)

```java
// CommuteRepository — 같은 날 출근이 이미 있으면 아무것도 바꾸지 않음
@Query(value = """
    INSERT INTO attendance (company_id, employee_id, work_date, commute_at, status, is_corrected)
    VALUES (:companyId, :employeeId, :workDate, :commuteAt, :status, false)
    ON DUPLICATE KEY UPDATE id = id
""", nativeQuery = true)
void insertCheckInIgnoreDuplicate(...);

// 퇴근은 조건부 UPDATE — 동시에 와도 1건만 갱신
@Query("UPDATE Attendance a SET a.leaveAt = :leaveAt WHERE ... AND a.commuteAt IS NOT NULL AND a.leaveAt IS NULL")
int updateLeaveAtIfNull(...);
```

### 2-4. 테스트 및 검증
- `CommuteRepositoryIntegrationTest`(실제 MySQL, 5건 통과): 출근 INSERT 2회 → 1행, 최초 시각·상태 유지 / 퇴근 2회 → 두 번째 0행 / 출근 없는 행에는 퇴근 미기록 / 반차 빈 행 보완.
- `CommuteEffectiveRuleTest`, `CommuteEffectiveWorkTimeTest`(8건 통과): 적용 규칙·근무시간 계산.
- `CommuteConcurrencyTest`(10스레드 동시 출근), `CommuteCheckOutConcurrencyTest`(10스레드 동시 퇴근): 존재하지만 **개발 DB·시드 데이터·현재 시각에 의존**해 격리 환경에서 실행하지 않았습니다. → [05-test-strategy](05-test-strategy.md)
- `CommuteServiceHalfDayTest`, `CommuteServiceFullDayWorkEventTest`: 현재 실패(서비스에 추가된 `EffectiveAttendanceRuleService` 목이 테스트에 없음). 테스트 코드 갱신 필요.

### 2-5. 결과와 한계
- 출근 중복 행은 DB 제약 수준에서 차단되고, 퇴근은 정확히 1회만 기록됩니다.
- **[확인 필요] 이른 출근 거부:** 2026-11-23(`385e4be1`)에 "출근 시각 이전에는 출근할 수 없습니다" 검증이 추가되었습니다. 팀 프로젝트 시점에는 이른 출근이 ON_TIME으로 기록됐습니다. 현재 코드대로면 09:00 규칙의 사원이 08:50에 출근할 수 없습니다. 의도한 정책인지 확인하고, 의도가 아니라면 수정·테스트가 필요합니다.
- 결근 배치는 주말만 제외하며 공휴일 달력을 보지 않습니다(`processAbsence`). 연차 판정 쪽은 달력을 사용합니다.

---

## 3. 근태 규칙 (회사 기본 · 사원별 예외)

### 3-1. 요구사항
- 회사마다 기본 출퇴근·점심 휴게 시간이 하나 있어야 합니다.
- 관리자는 특정 사원에게 **기간을 정해** 다른 근무 시간을 줄 수 있고, 같은 사원의 활성 예외 규칙 기간은 겹치면 안 됩니다(겹치면 어떤 규칙을 적용할지 결정할 수 없음).

### 3-2. 기간 중복 판정 규칙
두 기간 `[from1, to1]`, `[from2, to2]`가 겹친다 ⇔ `from1 ≤ to2 AND to1 ≥ from2` (종료일 NULL = 무기한)

| 경계 케이스 | 결과 | 테스트 |
|---|---|---|
| 끝나는 날 = 시작하는 날 | 겹침 | `touchingBoundaryOverlaps` |
| 다음 날 시작 | 겹치지 않음 | `nextDayDoesNotOverlap` |
| 기존 규칙이 무기한 / 새 규칙이 무기한 | 겹침 | `existingOpenEndedPeriodOverlaps`, `newOpenEndedPeriodOverlaps` |
| 다른 사원·다른 회사·비활성 규칙 | 겹치지 않음 | `differentEmployee…`, `differentCompany…`, `inactiveRule…` |
| 수정 시 자기 자신 제외 | 제외 | `excludesCurrentRule` |

### 3-3. 동시 등록 방지 (`d4676e9f`, 2026-10)
- **문제:** "겹치는 규칙이 있는지 조회 → 없으면 저장"은 두 요청이 동시에 조회하면 둘 다 "없음"을 보고 저장할 수 있습니다. 겹치는 행이 아직 없으므로 그 조회에 `FOR UPDATE`를 걸어도 잠글 행이 없습니다.
- **해결:** 먼저 **부모인 사원 행을 `PESSIMISTIC_WRITE`로 잠그고**(`findByIdAndCompanyIdForUpdate`), 그다음 기간 중복을 조회합니다. 같은 사원에 대한 등록·수정이 직렬화됩니다. 수정 시에는 규칙 행도 `refresh(PESSIMISTIC_WRITE)`로 최신 상태를 다시 읽습니다.
- 팀 프로젝트 기간 수정(`74ac4374`, 2026-01-13)은 애플리케이션 조회 기반 중복 검사였습니다.

### 3-4. 회사 기본 규칙 1개 보장 (`c57fd43f`, 2026-10)
- `attendance_rule`에 `uk_attendance_rule_company (company_id)` 유니크 제약. 회사 생성 이벤트가 중복 발행되거나 동시에 처리돼도 기본 규칙은 1개.
- `AttendanceRuleConcurrencyTest`(실제 MySQL, 2스레드 동시 초기화 → 1개) **통과**.

### 3-5. 한계
- 예외 규칙 **동시 등록 자체를 재현하는 테스트는 없습니다.** 기간 판정은 실제 MySQL 순차 테스트 18건(저장소 11 + 서비스 7)으로 검증했습니다. → 추가 테스트 제안은 [05](05-test-strategy.md#추가-테스트-제안)
- 기본 규칙 서비스 통합 테스트 3건은 기대 예외 타입(`IllegalArgumentException`)이 현재 코드(`InvalidRequestException`)와 달라 실패합니다. 검증 동작 자체는 정상입니다.

---

## 4. 연차 자동 부여 (핵심)

### 4-1. 변천

| 시기 | 방식 | 특징 |
|---|---|---|
| 팀 프로젝트 (`f0e4082c` 2025-12-27 ~ `5bac32b4` 2026-01-15) | **회계연도 일괄 부여**: 매년 1/1 배치가 `ANNUAL_REGULAR`(15 + 근속 가산, 최대 25) 또는 입사 첫해 `ANNUAL_PROPORTIONAL`(비례) 지급 | 출근율 평가 없음, 중복 방지는 `existsAnnualLeaveForYear` 조회 후 저장 |
| 2026-11-23 (`385e4be1`) | **입사일 기준** 월별 연차(1년 미만) + 정기 연차(1년 이상, 출근율 80%) | 근로기준법 제60조 구조 반영, DB 제약·원자적 증가·락 |
| 2026-11-25 (`b6a217c8`, `41dc89bc`, `86cac0d6`) | 서비스 책임 분리, 날짜별 근태 판정 통합, 정기 연차 누락 버그 수정, 출근율 80% 미만 월별 연차, ShedLock | |

> 회계연도 방식에서 입사일 방식으로 바꾼 이유는 커밋 메시지·문서에 기록이 없어 **[확인 필요]**. 코드상으로는 출근율 평가와 월별 개근 연차가 추가되어 법정 기준에 가까워졌습니다.

### 4-2. 비즈니스 규칙 (현재 코드)

| 대상 | 발생일 | 조건 | 일수 | 사용 기한 | grant_type |
|---|---|---|---|---|---|
| 입사 1년 미만 | 입사 후 매월 같은 날 (최대 11회) | 직전 1개월 **개근** | 1일 | 입사 1년차 마지막 날 | `ANNUAL_MONTHLY` |
| 입사 1년 이상, 출근율 ≥ 80% | 입사 기념일 | 직전 1년 출근일/소정근로일 ≥ 80% (정수 비교, 반올림 없음) | `min(15 + (근속연수-1)/2, 25)` | 발생일 + 1년 - 1일 | `ANNUAL_REGULAR` |
| 입사 1년 이상, 출근율 < 80% | 입사 기념일 | 직전 1년의 개근한 달 수 | 개근 월 수 (최대 12) | 정기 연차와 동일 | `ANNUAL_BELOW80_MONTHLY` |

**날짜별 근태 판정** (`DailyAttendanceClassifier`, 월별·연간 공통)
- 주말·공휴일·유급휴일 → 소정근로일 아님
- 달력 누락, 무급휴일, 결재 대기 휴가, 승인 기록 중첩 → **미확정(보류)**
- 승인된 출근 인정 종일 휴가 → 출근 인정 (실제 출근 기록과 겹치면 미확정)
- 오전·오후 반차 → 실제 출퇴근 시각이 반차 정책을 충족하면 출근 인정
- 일반 근태: ABSENT → 결근, 출근 시각 있는 ON_TIME·LATE → 출근

> **원칙: 애매하면 지급하지 않고 보류한다.** 미확정일이 하루라도 있으면 지급하지 않고 다음 배치에서 다시 평가합니다.

### 4-3. 설계 시 고려 사항
1. **여러 파드·재실행에서도 한 번만 지급** → 발생 이력 유니크 제약 `(employee_id, grant_type, grant_date)` + `saveAndFlush`로 즉시 위반 감지
2. **잔여량 갱신 손실 방지** → `INSERT … ON DUPLICATE KEY UPDATE total_granted = total_granted + :days`
3. **이력과 잔여량의 원자성** → 같은 트랜잭션. 잔여량 저장 실패 시 이력도 롤백(테스트로 확인)
4. **한 직원 실패가 배치 전체를 멈추지 않게** → 배치 서비스(대상 선정·실패 격리)와 지급 서비스(직원 1명 = 트랜잭션 1개) 분리
5. **놓친 날 복구** → 정기 연차는 "오늘이 기념일인 직원"이 아니라 "가장 최근 기념일분이 아직 없는 직원"을 매일 재평가(다음 기념일 전까지)
6. **중복 실행 자체 방지** → ShedLock으로 배치당 1개 파드만 실행

### 4-4. 핵심 코드

```java
// LeaveGrantWriter — 호출자 트랜잭션 안에서만 실행 (MANDATORY)
@Transactional(propagation = Propagation.MANDATORY)
public void grant(Long companyId, Long employeeId, LocalDate grantDate,
                  BigDecimal days, String grantType, LocalDate expirationDate) {
    leaveGrantRepository.saveAndFlush(LeaveGrant.issue(...)); // uk_leave_grant_event 위반 시 즉시 예외
    leaveBalanceRepository.addGrantedDaysAtomically(companyId, employeeId, grantDate.getYear(), days);
}
```
```sql
-- LeaveBalanceRepository.addGrantedDaysAtomically
INSERT INTO leave_balance (company_id, employee_id, year, total_granted, remaining_days)
VALUES (:companyId, :employeeId, :year, :days, :days)
ON DUPLICATE KEY UPDATE total_granted = total_granted + :days,
                        remaining_days = remaining_days + :days
```
```java
// AccrualSchedule — 오늘 이전의 가장 최근 입사 기념일 (2월 29일 입사자는 평년 2월 28일)
public static LocalDate latestRegularGrantDate(LocalDate hireDate, LocalDate today) {
    int years = today.getYear() - hireDate.getYear();
    if (hireDate.plusYears(years).isAfter(today)) years--;
    return years < 1 ? null : hireDate.plusYears(years);
}
```

### 4-5. 연차 차감
- 결재 최종 승인 → `LeaveService.deduction` → `LeaveUsageAllocationService.allocateApprovedLeave`
- 직원의 발생분을 `SELECT … FOR UPDATE`(만료일 → 발생일 → id 순)로 잠근 뒤, 휴가 기간에 사용 가능한 발생분부터 배분하고 `leave_usage_allocation`에 기록합니다. 승인 취소 시 같은 기록으로 복구합니다.

### 4-6. 테스트 및 검증 (2026-11-25 격리 환경 실행)

| 테스트 | 건수 | 결과 |
|---|---|---|
| `LeaveGrantIntegrationTest` (실제 MySQL) | 11 | 10 통과 / 1 실패(신규 기능 반영 전 단언) |
| `AnnualLeaveAccrualPolicyTest`, `AccrualScheduleTest` (경계값) | 18 | 통과 |
| `MonthlyAttendanceServiceTest`, `AnnualAttendanceServiceTest` | 39 | 통과 |
| `MonthlyLeaveAccrualFlowTest`, `RegularAnnualLeaveGrantTest`, `RegularLeaveAccrualBatchServiceTest` | 20 | 통과 |
| `LeaveDeductionFlowTest` | 6 | 통과 |

→ 상세: [05-test-strategy](05-test-strategy.md)

### 4-7. 한계
- **차감 경로의 연도별 합계 갱신**(`LeaveUsageAllocationService.changeBalance`)은 엔티티 조회 후 덮어쓰기라, 배치 지급과 겹치면 `leave_balance` 합계에 갱신 손실이 생길 수 있습니다. 실제 사용 가능 여부 판단 기준인 `grant_history.remaining_days`는 락으로 보호됩니다. (코드 분석, 테스트 없음)
- `leave_balance`는 **발생일의 달력 연도**로 합산되어, 입사일 기준 사용 기한과 연도 구분이 일치하지 않습니다.
- 법정 출근 간주 기간(출산휴가·육아휴직·산재 등)을 저장하는 데이터가 없어, 해당 직원은 정기 연차가 계속 보류됩니다(`AnnualAttendanceExceptionPolicy`는 분류만 하고 미연결).
- 미지급 직원을 매일 재평가하므로 직원 수가 늘면 배치 비용이 증가합니다.
- ShedLock은 코드·DDL만 반영됐고 운영 DB 적용·동작은 미확인 **[확인 필요]**.

---

## 5. 관리자 대시보드·정정
- 금일 전사 인원과 정상·지각·결근·휴가·외근·출장 인원 요약, 기간·상태·이름/사번 검색 목록.
- 관리자 정정 시 사유를 남기고 `is_corrected = true`로 표시합니다. 일일 근무상태 동기화(`LeaveWorkStatusSyncService.upsertTodayAttendance`)는 정정된 행과 실제 출퇴근 시각이 있는 행을 덮어쓰지 않습니다.
- 정정 시 해당 사원에게 알림 전송(`6075c22b`, 2026-01-11, 알림 인프라는 팀원 구현 사용).
