# OrbitFlow 사용자 매뉴얼: 소스 코드 근거 추적 문서

대상 문서: `docs/rag-chunking-eval/manual/orbitflow-user-manual.md` v1.0
분석 기준 커밋: `c72ec14a` (작업 트리에 커밋되지 않은 변경 있음, 근태·연차 리포지토리 파일 일부)
목적: 매뉴얼의 각 규칙이 어떤 코드에서 나왔는지 기록합니다. 매뉴얼을 고칠 때, 혹은 챗봇 평가의 정답 근거를 검증할 때 이 문서로 대조합니다.

경로 약어: `B` = `src/main/java/com/finalproj/orbitflow/`, `R` = `src/main/resources/`

---

## 1. 근거 추적 표

### 2장 회사 가입, 로그인, 계정

| 규칙 ID | 매뉴얼 위치 | 규칙 | 근거 |
|---|---|---|---|
| AUTH-01 | 2.1 | 계속사업자만 가입, 중복 사업자번호·회사명·이메일 거절 | `B/hr/company/service/CompanyService.java` 예외 메시지 |
| AUTH-02 | 2.1 | 가입 시 조직 4단계(회사→기본생성본부→기본생성부→기본생성팀), 조직 게시판 생성 | `CompanyService.signup` 105~150행 |
| AUTH-03 | 2.1 | 직급 사장~사원 6개, 직책 사장·본부장·부장·팀장·팀원 | `CompanyService.seedDefaultRanks`, `seedDefaultPositionCategories` |
| AUTH-04 | 2.1 | 기본 근태 규칙 09:00~18:00, 점심 12:00~13:00, 60분 | `B/attendance/rule/service/AttendanceRuleService.createDefaultAttendanceRule` 740~744행, `AttendanceRuleEventListener` |
| AUTH-05 | 2.1 | 대표 관리자 이름·사번 `ADMIN-{회사ID}`·입사일·ACTIVE·COMPANY_ADMIN | `B/hr/employee/entity/Employee.createAdmin` 141~149행 |
| AUTH-06 | 2.1 | 반차 시간 정책은 가입 시 생성되지 않음 | `CompanyService`·`AttendanceRuleEventListener`에 `LeaveTimePolicy` 생성 없음, `LeaveTimePolicyService.getPolicy`가 미설정 시 예외 |
| AUTH-07 | 2.2 | 로그인 ID는 이메일, ACTIVE 아니면 "계정이 활성 상태가 아닙니다." | `B/auth/controller/AuthController.login`, `R/templates/auth/login.html` |
| AUTH-08 | 2.2 | 세션 최대 20시간 | `B/auth/service/AuthService` `REFRESH_TOKEN_TTL_SECONDS = 60*60*20` |
| AUTH-09 | 2.2 | 만료 1분 전 경고, 연장 가능 | `R/static/js/common.js` `WARNING_BEFORE_MS = 1*60*1000`, `extendSession()` |
| AUTH-10 | 2.3 | 신규 사원 TEMP 생성, 활성화 링크로 비밀번호 설정 후 ACTIVE | `EmployeeService.create`, `B/email/controller/AccountActivateController.activate` |
| AUTH-11 | 2.3 | 활성화 링크 30분, 1회용 | `B/email/service/EmailVerificationService.sendActivateMail` (30), `verify` |
| AUTH-12 | 2.3, 2.4 | 비밀번호 영문·숫자·특수문자 포함 8자 이상 | `B/email/dto/PasswordActivateReqDto`, `PasswordResetReqDto` `@Pattern` |
| AUTH-13 | 2.4 | 재설정 링크 15분, ACTIVE 계정만 | `EmailVerificationService.requestPasswordReset` (15), `PasswordResetController` 41행 |

### 3~4장 조직, 사원, 권한

| 규칙 ID | 매뉴얼 위치 | 규칙 | 근거 |
|---|---|---|---|
| ORG-01 | 3.1 | 조직도 사원 정보 항목, 메시지 보내기, 서명 등록 | `R/templates/organization/tree.html` |
| ORG-02 | 3.1 | 근무상태 6종 | `B/hr/employee/enums/WorkStatus.java` |
| ORG-03 | 3.1 | 전날 휴가·출장·외근 상태는 매일 퇴근으로 초기화 | `B/attendance/leave/service/LeaveWorkStatusSyncService.updateAllEmployeesWorkStatus` 62~74행 |
| ORG-04 | 3.3 | 조직 관리 제약 | `B/hr/organization/service/OrgService.java` 예외 메시지 |
| ORG-05 | 3.3 | 조직 카테고리 제약 | `B/hr/orgCategory/service/OrgCategoryService.java` |
| ORG-06 | 3.3 | 직급 제약 | `B/hr/rank/service/RankService.java` |
| ORG-07 | 3.3 | 직책 제약(HEAD 1개, 50자 등) | `B/hr/positionCategory/service/PositionCategoryService.java` |
| EMP-01 | 3.4 | 등록 항목과 필수 여부 | `R/templates/admin/employee/list.html` 사원 추가 폼(* 표시) |
| EMP-02 | 3.4 | 이메일·내선 중복 거절 | `EmployeeService.create` 152~163행 |
| EMP-03 | 3.4, 4.2 | 관리자 계정 생성·권한 변경·사번 변경은 COMPANY_ADMIN만 | `EmployeeService.create` 166~171행, `update` 273행, 428~433행 |
| EMP-04 | 3.4 | 상태 전환 표 | `EmployeeService.handleStatusChange` 497~530행 |
| EMP-05 | 3.4 | 퇴사 처리 효과 | `EmployeeService.processResignation` 545~551행 |
| EMP-06 | 3.4 | 활성화 메일 버튼은 TEMP 사원에게만 표시 | `R/static/js/admin-employee-detail.js` 140~170행 |
| ADM-01 | 4.1 | 관리자 메뉴 구성 | `R/templates/sidebar/admin-sidebar.html` |
| ADM-02 | 4.1 | 관리자 메뉴는 ADMIN, COMPANY_ADMIN만 표시 | `R/static/js/common.js` 442행, `B/global/security/SecurityConfig` `/api/admin/**` |

### 5~6장 출퇴근, 근태

| 규칙 ID | 매뉴얼 위치 | 규칙 | 근거 |
|---|---|---|---|
| CMT-01 | 5.2 | 기준 근무 시간 = 예외 규칙 우선, 없으면 회사 기본 | `B/attendance/rule/service/EffectiveAttendanceRuleService.resolve` |
| CMT-02 | 5.3 | 기준 출근 시각 이전 출근 불가 | `B/attendance/commute/service/CommuteService.checkIn` `currentTime.isBefore(startTime)` |
| CMT-03 | 5.3 | 초 단위 비교, 기준 시각 초과 시 지각 | `CommuteService.determineAttendanceStatus` (`withNano(0).isAfter`) |
| CMT-04 | 5.3, 8.6 | 승인 오전반차면 지각 기준이 오전반차 후 출근시간 | `CommuteService.checkIn` `approvedMorningHalfDay` 분기 |
| CMT-05 | 5.4 | 자리비움 조건 | `CommuteService.startAway`, `endAway`, `R/static/js/attendance/commute.js` `updateButtonStates` |
| CMT-06 | 5.5 | 기준 퇴근 시각 이전 퇴근 불가, 오후반차는 반차 퇴근시간 | `CommuteService.checkOut`, `validateCheckOutTime` |
| CMT-07 | 5.6 | 승인 출장·종일 외근 기간 출퇴근·자리비움 불가 | `CommuteService.validateNotOnApprovedOutsideWork` |
| CMT-08 | 5.6 | 휴가·출장·외근 중 버튼 비활성화 및 안내 문구 | `commute.js` 281~293행, 300~310행 |
| CMT-09 | 5.7, 6.2 | 평일 출근 기록 없으면 다음 날 00:01 결근 | `B/attendance/monthlyhistory/scheduler/AttendanceScheduler.processAbsence` (`0 1 0 * * *`) |
| CMT-10 | 5.8 | 근무 시간 = 퇴근 − 출근(휴게 미차감) | `AttendanceHistoryService` 34·57행, `AttendanceDashboardService` 168행 |
| CMT-11 | 5.9 | 같은 날 승인 반차 2건이면 오류 | `CommuteService.hasApprovedHalfDay` |
| ATT-01 | 6.1 | 근태 상태 7종 | `B/attendance/commute/enums/AttendanceStatus.java` |
| ATT-02 | 6.2 | 배치 순서 00:01 → 00:05 → 00:10 → 00:20 → 00:25 | `AttendanceScheduler`, `B/attendance/leave/scheduler/LeaveScheduler` cron |
| ATT-03 | 6.3 | 대시보드 요약·필터 항목 | `R/templates/admin-attendance/admin-dashboard.html` |
| ATT-04 | 6.3 | 정정 상태 정상/결근, 사유 필수 최대 40자, 알림. 화면은 상태·사유만 전송(시각 미전송) | `admin-dashboard.html`, `R/static/js/admin-attendance/dashboard.js` 272행, `AttendanceDashboardService.updateAttendanceRecord` 197~240행, `Attendance.updateTimeByAdmin`(null이면 기존 값 유지) |
| ATT-05 | 6.3 | 출근 시각 없는 정상 기록은 연차 평가에서 판정 보류 | `DailyAttendanceClassifier.classifyDay` 7단계 `commuteAt != null ? ATTENDED : UNDETERMINED` |
| RULE-01 | 6.4.1 | 기본 규칙 입력 검증 | `AttendanceRuleService` 예외 메시지, `R/static/js/admin-attendance/rule.js` |
| RULE-02 | 6.4.2 | 반차 시각은 근무시간 안, 점심 내부 불가, 둘 다 필수 | `B/attendance/leave/service/LeaveTimePolicyService.validateTime`, `LeaveTimePolicy.changeTimes` |
| RULE-03 | 6.4.3 | 예외 규칙 기간 중복 금지, 시작일 필수, 수정 가능 항목 | `AttendanceRuleService` 메시지, `admin-rule.html` 수정 모달 |

### 7장 연차 발생과 사용

| 규칙 ID | 매뉴얼 위치 | 규칙 | 근거 |
|---|---|---|---|
| LV-01 | 7.1 | 00:20 월별, 00:25 정기, Asia/Seoul | `LeaveScheduler` cron, `zone` |
| LV-02 | 7.1 | 자동 발생은 운영 설정 플래그로 켜야 동작 | `LeaveScheduler` `orbitflow.leave.accrual-enabled`, `regular-accrual-enabled` (기본값 false) |
| LV-03 | 7.2 | 월별 연차 11회, 입사일+n개월, 직전 1개월 개근 시 1일 | `B/attendance/leave/service/accrual/AccrualSchedule` `MONTHLY_GRANT_COUNT=11`, `MonthlyLeaveAccrualService.grantIfPerfect` |
| LV-04 | 7.2 | 월별 연차 사용 기한 = 입사 1년 전날 | `AccrualSchedule.firstYearEnd` |
| LV-05 | 7.2 | 보류 시 매일 재평가, 1년 경과 후 소급 없음 | `MonthlyLeaveAccrualService.grantDueMonthlyLeaves` 주석·`isInFirstYear` |
| LV-06 | 7.2 | 2월 29일 입사자 처리 | `AccrualSchedule` 클래스 주석(`plusYears/plusMonths`) |
| LV-07 | 7.3 | 정기 연차 발생일 = 정확한 입사 기념일, 평가 기간 직전 1년 | `AccrualSchedule.isRegularGrantDate`, `regularPeriodStart` |
| LV-08 | 7.3 | 80% 정확 비교(정수 연산) | `AnnualLeaveAccrualPolicy.evaluate` `attended*100 >= scheduled*80` |
| LV-09 | 7.3 | 미확정일 있으면 보류 | `AnnualLeaveAccrualPolicy.evaluate` `undeterminedDays > 0` |
| LV-10 | 7.3 | 근속연수 = 연도 차, 일수 = min(15 + (n−1)/2, 25) | `AccrualSchedule.yearsOfService`, `AnnualLeaveAccrualPolicy.evaluate` |
| LV-11 | 7.3 | 정기 연차 사용 기한 = 발생일+1년−1일 | `AccrualSchedule.regularExpirationDate` |
| LV-12 | 7.3 | 다음 기념일 전까지 매일 재평가 | `RegularLeaveAccrualBatchService.run` → `AccrualSchedule.latestRegularGrantDate` |
| LV-13 | 7.4 | 80% 미만: 12구간 개근 수만큼 기념일에 1건 지급 | `RegularLeaveAccrualService.grantBelow80MonthlyLeave` |
| LV-14 | 7.4 | 한 구간이라도 보류면 전체 보류, 0개월이면 미지급 | 같은 메서드 `UNDETERMINED → return`, `perfectMonths == 0` |
| LV-15 | 7.4 | 80% 미만 지급 후 80% 이상이 되면 자동 지급 안 함 | `RegularLeaveAccrualService` `ELIGIBLE` 분기 `below80MonthlyLeaveGranted` |
| LV-16 | 7.5 | 날짜별 판정 8단계 | `B/attendance/leave/service/DailyAttendanceClassifier.classifyDay` 클래스 주석과 구현 |
| LV-17 | 7.5 | 연차(종일) 출근 인정, 실제 출근 기록과 겹치면 보류 | `ApprovedFullDayLeavePolicy.isRecognized`, `classifyLeaveDay` |
| LV-18 | 7.5 | 오전·오후반차 시간 충족 판정 | `DailyAttendanceClassifier.isPartialDayFulfilled` |
| LV-19 | 7.5 | 반반차 자동 인정 안 함 | `isPartialDayFulfilled` 오전/오후반차가 아니면 false |
| LV-20 | 7.5 | 검토 필요 유형은 운영 설정 목록에 있을 때만 인정 | `ApprovedReviewLeavePolicy.isRecognized`, `orbitflow.leave.review-credit-types` |
| LV-21 | 7.5 | 개근/비개근/보류 집계 | `MonthlyAttendanceService.evaluate` |
| LV-22 | 7.5 | 법정 출근 간주 기간 유형 없음 | `sql/insert.sql` `leave_type` 시드 11종, `AnnualAttendanceExceptionPolicy`는 호출처 없음 |
| LV-23 | 7.6 | 차감은 최종 승인 시 | `DocumentApprovalApplicationService.approve` → `ApprovalEventTxService.processVacationApproval` → `LeaveService.deduction` |
| LV-24 | 7.6 | 차감 일수 = 근무일 × 단위 | `B/approval/document/service/domain/LeaveCalculationService.calculate` |
| LV-25 | 7.6 | 근무일 = 평일 중 WORKDAY·UNPAID_HOLIDAY | `CalendarWorkingDayService`, `CalendarDay.isChargeableForLeave`, `CalendarDayType` |
| LV-26 | 7.5, 7.6 | 공휴일은 공휴일 API, 5월 1일 근로자의 날 유급휴일 | `CalendarInitService.generateBaseYear`, `applyFixedPaidHolidays` |
| LV-27 | 7.6 | 차감 순서: 만료일 → 발생일 → ID 오름차순 | `LeaveGrantLockRepository.lockEmployeeGrants` ORDER BY |
| LV-28 | 7.6 | 차감 가능 조건 3가지 | `LeaveUsageAllocationService.eligible` |
| LV-29 | 7.7 | 연도 요약 = 해당 연도 발생분 | `LeaveQueryService.getMySummary`, `LeaveUsageAllocationService.changeBalance`(발생 연도 기준) |

### 8~9장 휴가, 출장

| 규칙 ID | 매뉴얼 위치 | 규칙 | 근거 |
|---|---|---|---|
| VAC-01 | 8.1, 9.1 | 휴가·출장·외근·회사 일정 양식은 일정 유형(BaseRole)로 구분 | `B/approval/form/template/group/enums/BaseRole.java`, `R/templates/admin-approval/home.html` |
| VAC-02 | 8.2 | 휴가 유형 11종과 차감 여부·단위 | `sql/insert.sql` 2119~2132행 `leave_type` (회사 ID 컬럼 없음 → 전사 공통) |
| VAC-03 | 8.4 | 신청 시 검증 5단계와 메시지 | `B/attendance/leave/service/AttendanceValidService.validateLeave`, `R/static/js/user-document/write.js` 3250~3330행 |
| VAC-04 | 8.5 | 승인 시 일정 등록(제목·설명), 오늘이면 VACATION, 반차 제외 | `ApprovalEventTxService.processVacationApproval` |
| VAC-05 | 8.5 | 반려 시 휴가 기록 반려 | `DocumentApprovalApplicationService.rejectInternal` → `AttendanceRecord::rejectedDocument` |
| VAC-06 | 8.7 | 승인 시점 연차 부족이면 승인 실패 | `LeaveUsageAllocationService.allocateApprovedLeave` "사용 가능한 연차가 부족합니다." (같은 트랜잭션 롤백) |
| TRP-01 | 9.3 | 근무일마다 일정 등록, 오늘이면 상태 변경, 이벤트 저장 | `ApprovalEventTxService.processAttendanceApproval` |
| TRP-02 | 9.4 | 회사 일정은 기본 근무시간으로 등록 | `ApprovalEventTxService.processCompanyEvent` |

### 10~12장 전자결재, 문서, AI

| 규칙 ID | 매뉴얼 위치 | 규칙 | 근거 |
|---|---|---|---|
| APV-01 | 10.1 | 문서 상태 DRAFT/SUBMITTED/IN_PROGRESS/APPROVED/REJECTED, 화면 표시 | `DocumentStatus`, `R/templates/user-document/my-submit.html` |
| APV-02 | 10.2 | 양식 목록 필터·컬럼, 생성 팝업 항목 | `R/templates/admin-approval/home.html` |
| APV-03 | 10.2 | 입력 항목 종류 | `B/approval/document/enums/FieldType.java` |
| APV-04 | 10.2 | 일정 컴포넌트 1개, 표 열 최대 10개 | `R/static/js/admin-form-template/build-structure.js` `TABLE_COLUMN_MAX = 10`, 경고 문구 |
| APV-05 | 10.2 | 결재선 단계 유형 3종과 동작 | `B/approval/line/service/ApprovalLineDomainService` `ORG_CATEGORY_CHAIN`, `ORG_AND_POSITION`, `FIXED_EMPLOYEE` |
| APV-06 | 10.2 | 연속 중복 결재자 제거 | `ApprovalLineDomainService.compressConsecutiveDuplicateApprovers` |
| APV-07 | 10.2 | 버전 활성화 시 이전 ACTIVE → INACTIVE, 버전+1, DRAFT만 삭제 | `FormTemplateService.publishFormTemplate`, `reviseFormTemplateByTemplateGroup`, 예외 메시지 |
| APV-08 | 10.3 | 상신 조건, 첫 결재자 대체, 알림 | `DocumentSubmitApplicationService.submit` |
| APV-09 | 10.3 | 상신 후 첨부 수정 불가 | `DocumentFileService` 183행 |
| APV-10 | 10.4 | 결재 대기함 필터·컬럼 | `R/templates/user-document/inbox.html` |
| APV-11 | 10.4 | 내 차례일 때만 승인·반려 버튼, 서명 없으면 서명 창 | `R/static/js/user-document/detail.js` `controlActionButtons` 1174~1205행 |
| APV-12 | 10.4 | 승인·반려 규칙, 다음 결재자 대체, 자동 반려 | `DocumentApprovalApplicationService.approve`, `reject`, `rejectBySystem` |
| APV-13 | 10.4 | 최종 승인 후 PDF 비동기 생성 | `PdfCreateEventHandler`, `R/static/js/user-document/pdf/pdfPolling.js` |
| APV-14 | 10.5 | 재기안 버튼 조건, 원본/재기안 이동 | `detail.js` 1313~1395행 |
| APV-15 | 10.6 | 서명 등록 | `detail.js` 252~350행, `tree.html` |
| DOC-01 | 11.1 | 기안함 필터·컬럼 | `my-submit.html` |
| DOC-02 | 11.3 | 이미지 항목은 이미지 파일만 | `DocumentFileService` 106행 |
| AI-01 | 12.1 | AI 양식 생성 입력값과 필수 검증 | `R/templates/admin-form-template/build-structure.html`, `build-structure.js` 경고 |
| AI-02 | 12.2 | 요약 1건, 완료·처리 중이면 재요청 불가, 작성자·결재자만 | `DocumentAiSummaryService.sendReqSummary` |
| AI-03 | 12.3 | 비교는 원본 문서 있을 때만 | `DocumentAiSummaryService.sendReqDiff` |

### 13~14장 매뉴얼, 챗봇

| 규칙 ID | 매뉴얼 위치 | 규칙 | 근거 |
|---|---|---|---|
| MAN-01 | 13.2 | 카테고리 이름 50자, 설명 255자 | `R/templates/admin-chatbot/admin-chatbot-manual.html` `maxlength` |
| MAN-02 | 13.2 | 활성 매뉴얼 있으면 카테고리 삭제 불가 | `ManualCategoryService.deleteCategory` |
| MAN-03 | 13.3 | TXT/PDF/DOC만 | `ManualDocumentProcessor.ALLOWED_EXTENSIONS` (2026-11-29 백필 공용화로 `ManualUploadService`에서 이동) |
| MAN-04 | 13.3 | 10MB (화면 검증) | `R/static/js/admin-chatbot/chatbot-manual.js` 115행 |
| MAN-05 | 13.3 | 텍스트 없는 문서 거절 | `ManualDocumentProcessor.parseAndSplit` `BlankDocumentException` (2026-11-29 이동) |
| MAN-06 | 13.3 | 인덱싱 실패 시 보상 처리와 메시지 | `ManualUploadService.uploadAndIndexingManual` 141~154행 |
| MAN-07 | 13.4 | 삭제 시 벡터 삭제, 삭제 문서 재활성화 불가 | `ManualUploadService.deleteManual`, `updateManualActive` |
| BOT-01 | 14.2 | 인사 문구, 카테고리 선택, 대화 시작 문구 | `R/static/js/chatbot/chatbot.js` 121~200행 |
| BOT-02 | 14.3 | 선택 카테고리의 활성 매뉴얼만 검색 | `ChatService.doAnswer` 필터(company_id, category_id, file_id) |
| BOT-03 | 14.3 | 근거 없음 문구, 출처 표기, 오류 문구 | `ChatService.NO_RESULT`, `ERROR_RESULT`, `ManualContextBuilder.finalizeAnswer` |
| BOT-04 | 14.4 | 이전 질문을 기억하지 않음 | `ChatService.sendMessage` → `answer(content, …)`: 대화 이력을 LLM에 전달하지 않음 |

### 15장 기타

| 규칙 ID | 매뉴얼 위치 | 규칙 | 근거 |
|---|---|---|---|
| ETC-01 | 15.1 | 일정 제목 20자, 설명 200자 | `R/templates/schedule/schedule.html` 카운터 |
| ETC-02 | 15.2 | 예약 상태, 사용자 취소, 관리자 반려·취소 사유 필수 | `ReservationStatusCode`, `ReservationService.cancelReservation`, `changeReservationStatus` |
| ETC-03 | 15.3 | 게시판 목록·글쓰기 항목 | `R/templates/board/board.html`, `board-write.html` |
| ETC-04 | 15.4 | 메시지 제목 100자, 내용 3,000자, 수신자 2자 검색 | `R/templates/message/message-send.html` |

---

## 2. 분석 중 발견한 코드·화면 불일치와 잠재 결함

매뉴얼은 실제 동작(서버 코드)을 기준으로 썼습니다. 아래 항목은 매뉴얼에 쓰지 않았거나, 쓰면서 동작 기준으로 표현을 정한 부분입니다. 챗봇 평가와 별개로 개발 측에서 확인이 필요합니다.

| ID | 내용 | 근거 | 매뉴얼 처리 |
|---|---|---|---|
| GAP-01 | 사원 추가 화면 안내 "최초 로그인 후 활성화됩니다"와 달리, TEMP 계정은 로그인 불가이며 활성화 링크로만 활성화됨 | `list.html` 안내문 vs `AuthController.login`, `AccountActivateController` | 서버 동작 기준으로 작성(2.3) |
| GAP-02 | 매뉴얼 카테고리 삭제 확인창 "속한 매뉴얼도 함께 삭제될 수 있습니다"와 달리, 활성 매뉴얼이 있으면 삭제가 거절됨 | `chatbot-manual.js` 342행 vs `ManualCategoryService.deleteCategory` | 서버 동작 기준(13.2) |
| GAP-03 | 메일 발송 빈이 `consoleMailSender`로 고정되어 있어 실제 메일이 발송되지 않고 로그로만 출력될 수 있음 | `EmailVerificationService` 생성자 `@Qualifier("consoleMailSender")` | 사용자 관점 절차(메일 수신)로 작성. 운영 환경 확인 필요 |
| GAP-04 | `attendance_rule.late_threshold_min`(시드 10분)은 저장만 되고 지각 판정에 쓰이지 않음 | `AttendanceRule.lateThresholdMin` 사용처 없음 | 매뉴얼에서 지각 유예 시간을 언급하지 않음 |
| GAP-05 | 결근 배치가 평일 공휴일에도 결근 기록을 만듦(달력 확인 없음). 연차 평가에서는 공휴일이 제외되어 영향 없음 | `AttendanceScheduler.processAbsence` | "평일"로 표현(5.7) |
| GAP-06 | `application-prod.yml`에 연차 자동 발생 플래그가 없어 운영 기본값 false → 운영에서 자동 발생 꺼짐 | `LeaveScheduler` `@Value(... :false)`, prod yml | 7.1에 "운영 설정에서 켜져 있을 때 동작" 명시 |
| GAP-07 | 경조휴가·병가 등 REVIEW_REQUIRED 유형은 `unit_days = 0`이라 출근 인정 설정에 넣어도 인정되지 않음(`unitDays == 1` 조건). 승인되면 해당 기간 연차 평가가 계속 보류됨 | `ApprovedReviewLeavePolicy` vs `leave_type` 시드 | 7.5에 "판정 보류" 동작으로 서술 |
| GAP-08 | 연차 만료 처리 배치 없음(`LeaveGrant.expire()` 호출처 없음). 만료 판단은 차감 시 날짜 비교로만 이루어짐 | `LeaveUsageAllocationService.eligible` | "사용 기한이 지난 연차는 차감에 사용되지 않음"으로 표현 |
| GAP-09 | 승인 취소 시 연차 복구(`LeaveService.releaseApprovedLeave`)는 구현되어 있으나 호출처(화면·API) 없음 | 호출처 검색 결과 없음 | 승인 취소 기능을 매뉴얼에 넣지 않음 |
| GAP-10 | 신청 검증의 잔여 연차는 "최근 연도 잔여 합계", 승인 시 차감은 "조건을 만족하는 부여 건 합계"로 기준이 다름 | `AttendanceValidService` vs `LeaveUsageAllocationService` | 8.7에 승인 실패 가능성 명시 |
| GAP-11 | 휴가 신청 검증은 승인된 휴가만 충돌로 보고, 결재 진행 중인 휴가와의 중복은 막지 않음 | `AttendanceValidService` `DocumentStatus.APPROVED` | "이미 승인된 휴가"로 정확히 표현(8.4) |
| GAP-12 | 세션 경고 상수 주석은 "30분 전"이지만 값은 1분 | `common.js` 511행 | 값 기준(1분) |
| GAP-13 | 휴가 유형 설명 시드에 "14시 출근/퇴근"이 있으나 실제 기준은 회사 반차 시간 정책 | `leave_type.description` vs `LeaveTimePolicy` | 설명 문구를 인용하지 않음 |
| GAP-15 | 근태 정정 API는 출퇴근 시각을 받을 수 있으나 화면은 보내지 않음. 결근→정상 정정 시 출근 시각이 없어 연차 평가에서 계속 판정 보류 → 월별·정기 연차 지급이 보류될 수 있음 | `dashboard.js` 272행, `DailyAttendanceClassifier` | 6.3에 동작 그대로 서술 |
| GAP-14 | `MonthlyLeaveLateReviewService`(월별 연차 사후 재검사)와 `AnnualAttendanceExceptionPolicy`는 화면·배치 호출처 없음 | 호출처 검색 | 매뉴얼에 넣지 않음 |

## 3. 화면 검증 범위와 한계

- 확인 방법: 각 화면의 Thymeleaf 템플릿 문구와 JS의 버튼 표시 조건·경고 문구를 서버 규칙과 대조했습니다.
- 실제 브라우저로 서비스를 띄워 모든 화면을 클릭해 확인하지는 않았습니다. 로컬 실행에 Redis와 외부 API 키(공휴일, 사업자 조회, S3)가 필요하고, 이번 작업 시점에 Docker 데몬이 꺼져 있었습니다. 따라서 "화면에서 실제 수행 가능한 절차"는 코드 수준 대조로만 검증되었습니다.
- 매뉴얼의 시간 예시(09:00 등)는 회사 가입 기본값입니다.
