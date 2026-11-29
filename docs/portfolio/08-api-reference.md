# 08. 담당 기능 API 상세

> 근거: `attendance`·`chatbot` 패키지 컨트롤러 15개(코드 기준, 2026-11-25). 같은 내용의 CSV: `orbitflow-api-attendance.csv`, `orbitflow-api-chatbot.csv`
> 권한: `/api/admin/**` = ADMIN·COMPANY_ADMIN (`SecurityConfig`), 그 외 `/api/**` = 로그인 사용자. 응답은 공통 `ResponseDto`(status, message, data).

## 출퇴근

| Method | URL | 기능 | 설명 | 요청 | 권한 |
|---|---|---|---|---|---|
| GET | `/api/attendance/active-rule` | 적용 근태 규칙 조회 | 오늘 나에게 적용되는 출퇴근·휴게 시간 조회 (사원별 예외 규칙이 있으면 우선, 없으면 회사 기본 규칙) | - | 사용자 |
| GET | `/api/attendance/today` | 오늘 근태 조회 | 오늘의 실제 출근·퇴근 시각과 근태 상태 조회 (기록이 없으면 미기록으로 표시) | - | 사용자 |
| POST | `/api/attendance/checkin` | 출근 | 현재 시각을 출근 시각으로 저장하고, 적용 근무 규칙 기준으로 정상(ON_TIME)/지각(LATE) 판정 후 근무 상태를 갱신. 승인된 반차·출장·외근 반영. 같은 날 중복 요청은 기존 기록 반환(멱등) | - | 사용자 |
| POST | `/api/attendance/checkout` | 퇴근 | 출근 기록과 퇴근 가능 시간(반차 정책 포함)을 확인한 뒤 퇴근 시각을 기록하고 근무 상태를 퇴근으로 변경. 조건부 UPDATE로 1회만 성공 | - | 사용자 |
| POST | `/api/attendance/away/start` | 자리비움 시작 | 근무 중 자리비움 상태로 전환 | - | 사용자 |
| POST | `/api/attendance/away/end` | 자리비움 종료 | 자리비움 해제 후 업무 복귀 | - | 사용자 |
| GET | `/api/attendance/work-status/{employeeId}` | 사원 근무 상태 조회 | 같은 회사 사원의 현재 근무 상태(근무 중·휴가·출장·외근 등) 조회 | path: employeeId | 사용자 |
| GET | `/api/attendance/history/monthly` | 월별 근태 내역 조회 | 월 또는 기간·근태 상태 조건으로 일자별 출퇴근 시각·근무 시간·근태 상태를 조회하고, 기간 내 총 근무 시간·지각 횟수·결근 일수를 함께 집계 | query: year, month, startDate, endDate, status(기본 ALL), page, size(기본 31) | 사용자 |

## 근태규칙

| Method | URL | 기능 | 설명 | 요청 | 권한 |
|---|---|---|---|---|---|
| GET | `/api/admin/rules/default` | 회사 기본 규칙 조회 | 회사 기본 출퇴근·점심 휴게 시간 조회 | - | 관리자 |
| PUT | `/api/admin/rules/default` | 회사 기본 규칙 수정 | 회사 기본 출퇴근·점심 휴게 시간 수정 (시간·휴게시간 유효성 검증) | body: defaultStartTime, defaultEndTime, defaultBreakMinutes, breakStartTime, breakEndTime | 관리자 |
| GET | `/api/admin/rules/exception` | 사원별 예외 규칙 목록 | 사원별 예외 근무 규칙 목록 조회 (대상 사원·사번, 적용 기간, 출퇴근·휴게 시간, 사유, 등록일) | - | 관리자 |
| GET | `/api/admin/rules/exception/{ruleId}` | 사원별 예외 규칙 상세 | 사원별 예외 근무 규칙 상세 조회 | path: ruleId | 관리자 |
| POST | `/api/admin/rules/exception` | 사원별 예외 규칙 등록 | 특정 사원의 기간별 예외 근무 시간 등록 (같은 사원의 기간 중복 방지) | body: employeeId, startTime, endTime, breakMinutes, reason, validFrom, validTo, breakStartTime, breakEndTime | 관리자 |
| PUT | `/api/admin/rules/exception/{ruleId}` | 사원별 예외 규칙 수정 | 예외 근무 규칙 수정 및 활성/비활성 전환 | path: ruleId / body: startTime, endTime, breakMinutes, reason, validFrom, validTo, isActive, breakStartTime, breakEndTime | 관리자 |
| DELETE | `/api/admin/rules/exception/{ruleId}` | 사원별 예외 규칙 삭제 | 예외 근무 규칙 삭제 | path: ruleId | 관리자 |
| GET | `/api/admin/rules/leave-time-policy` | 반차 시간 정책 조회 | 회사별 오전반차 복귀 시각·오후반차 퇴근 시각 조회 | - | 관리자 |
| PUT | `/api/admin/rules/leave-time-policy` | 반차 시간 정책 수정 | 회사별 오전반차 복귀 시각·오후반차 퇴근 시각 저장 | body: morningHalfReturnTime, afternoonHalfLeaveTime | 관리자 |

## 대시보드

| Method | URL | 기능 | 설명 | 요청 | 권한 |
|---|---|---|---|---|---|
| GET | `/api/admin/attendance/summary` | 금일 근태 요약 | 오늘 전사 인원과 정상출근·지각·결근·휴가·외근·출장 인원 요약 | - | 관리자 |
| GET | `/api/admin/attendance/list` | 전사 근태 목록 | 회사 전체 직원의 출근·퇴근 시각, 근무 시간, 근태 상태 조회. 기간·근태 상태·이름/사번 검색, 페이지 단위 조회 | query: startDate, endDate, status, keyword, page, size | 관리자 |
| PATCH | `/api/admin/attendance/update/{id}` | 근태 기록 정정 | 관리자가 근태 상태·출퇴근 시각을 사유와 함께 정정 (정정 기록은 자동 동기화에서 보호) | path: id / body: employeeId, status, correctionReason, commuteAt, leaveAt | 관리자 |

## 연차/휴가

| Method | URL | 기능 | 설명 | 요청 | 권한 |
|---|---|---|---|---|---|
| GET | `/api/leave/summary` | 연차 요약 조회 | 선택한 연도의 부여·사용·잔여 연차와 입사일 조회 | query: year(선택, 기본 올해) | 사용자 |
| GET | `/api/leave/history` | 휴가 신청 내역 조회 | 내 휴가 신청 내역과 결재 상태 조회 (필터, 페이지네이션) | query: year, typeName, status, startDate, endDate, page, size | 사용자 |
| GET | `/api/leave/usage` | 연차 차감 내역 조회 | 연도별 연차 사용(차감) 내역 조회 | query: year, typeName, status, startDate, endDate, page, size | 사용자 |
| GET | `/api/leave/types` | 휴가 유형 목록 | 신청 가능한 휴가 유형 조회 (연차 차감 유형만 필터 가능) | query: isCountable(선택) | 사용자 |
| GET | `/api/leave/remaining` | 잔여 연차 조회 | 만료되지 않은 발생분 기준 현재 사용 가능한 잔여 연차 조회 | - | 사용자 |
| POST | `/api/leave/validate` | 휴가 신청 사전 검증 | 결재 상신 전 신청 기간의 근무일·휴일, 출장·외근 충돌, 잔여 연차를 검증해 차감 예정 일수 반환 | body: startDate, endDate, leaveTypeId | 사용자 |

## AI 챗봇

| Method | URL | 기능 | 설명 | 요청 | 권한 |
|---|---|---|---|---|---|
| POST | `/api/auth/chatbot/ask` | 단건 질문 | 대화 저장 없이 회사 매뉴얼(RAG) 기반으로 질문에 답변 | body: question, categoryId(선택) | 사용자 |
| POST | `/api/auth/chatbot/conversations` | 대화방 생성 | 매뉴얼 카테고리를 지정해 새 챗봇 대화방 생성 | body: manualCategoryId | 사용자 |
| GET | `/api/auth/chatbot/conversations` | 대화방 목록 | 내 챗봇 대화방 목록 조회 | - | 사용자 |
| GET | `/api/auth/chatbot/conversations/{conversationId}/messages` | 대화 메시지 조회 | 대화방의 질문·답변 메시지 이력 조회 (본인 대화방만) | path: conversationId | 사용자 |
| POST | `/api/auth/chatbot/conversations/{conversationId}/messages` | 메시지 전송 | 질문 전송 → 매뉴얼 벡터 검색(RAG)으로 답변 생성 후 질문·답변 저장 | path: conversationId / body: content | 사용자 |
| GET | `/api/manual/categories` | 매뉴얼 카테고리 조회 (사용자) | 챗봇 대화 시 선택할 활성 매뉴얼 카테고리 목록 | - | 사용자 |

## 매뉴얼 관리

| Method | URL | 기능 | 설명 | 요청 | 권한 |
|---|---|---|---|---|---|
| POST | `/api/admin/manual/upload` | 매뉴얼 업로드 | 매뉴얼 파일 업로드 후 텍스트 분할·임베딩하여 벡터 DB(Chroma)에 학습 | multipart: file, categoryId | 관리자 |
| GET | `/api/admin/manual/list` | 매뉴얼 목록 | 회사 매뉴얼 목록 조회 (카테고리 필터) | query: categoryId(선택) | 관리자 |
| GET | `/api/admin/manual/categories` | 매뉴얼 카테고리 목록 | 관리 화면용 활성 매뉴얼 카테고리 목록 | - | 관리자 |
| DELETE | `/api/admin/manual/{manualId}` | 매뉴얼 삭제 | 매뉴얼을 삭제 상태로 변경하고 벡터 DB의 임베딩 제거 | path: manualId | 관리자 |
| PATCH | `/api/admin/manual/{manualId}/active` | 매뉴얼 활성 상태 변경 | 매뉴얼을 챗봇 검색 대상에 포함/제외 | path: manualId / query: isActive | 관리자 |
| POST | `/api/admin/manual/categories` | 매뉴얼 카테고리 생성 | 매뉴얼 카테고리 생성 | body: categoryName, description, sortOrder | 관리자 |
| PUT | `/api/admin/manual/categories/{categoryId}` | 매뉴얼 카테고리 수정 | 매뉴얼 카테고리 수정 | path: categoryId / body: categoryName, description, sortOrder | 관리자 |
| DELETE | `/api/admin/manual/categories/{categoryId}` | 매뉴얼 카테고리 삭제 | 매뉴얼 카테고리 삭제 | path: categoryId | 관리자 |

## 화면 라우트 (Thymeleaf)

| URL | 화면 | 분류 |
|---|---|---|
| `/view/attendance/commute` | 출퇴근·자리비움 화면 | 사용자 |
| `/view/attendance/monthly` | 월별 근태 내역 화면 | 사용자 |
| `/view/attendance/annual-leave` | 내 연차 현황 화면 | 사용자 |
| `/view/attendance/leave-history` | 휴가 신청 현황 화면 | 사용자 |
| `/view/admin/attendance/dashboard` | 관리자 근태 대시보드 화면 | 관리자 |
| `/view/admin/attendance/rules` | 회사 기본·사원별 예외 규칙, 반차 정책 관리 화면 | 관리자 |
| `/view/admin/chatbot` | 매뉴얼 업로드·카테고리 관리 화면 | 관리자 |

> 화면 경로(`/view/**`)는 보안 설정상 `permitAll`이며, 화면에 표시되는 데이터는 인증이 필요한 API로 조회합니다.

REST API 총 {n}개, 화면 {len(views)}개.
