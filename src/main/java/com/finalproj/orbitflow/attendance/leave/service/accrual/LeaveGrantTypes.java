
package com.finalproj.orbitflow.attendance.leave.service.accrual;

/**
 * grant_history.grant_type 값.
 *
 * 중복 지급 판단(uk_leave_grant_event)의 키이므로
 * 값을 바꾸면 기존 이력과의 중복 검사가 깨진다.
 */
public final class LeaveGrantTypes {

    /** 입사 1년 미만 월별 개근 연차 (1일) */
    public static final String MONTHLY = "ANNUAL_MONTHLY";

    /** 입사 1주년 이후 정기 연차 (15~25일) */
    public static final String REGULAR = "ANNUAL_REGULAR";

    /**
     * 입사 1년 이상이지만 직전 1년 출근율 80% 미만인 직원의
     * 월별 개근 연차 (근로기준법 제60조 제2항, 개근 1개월당 1일).
     *
     * 입사 기념일에 개근한 달 수만큼 한 건으로 지급한다.
     * MONTHLY와 같은 값을 쓰면 입사 1년차 월별 연차와
     * 같은 발생일에서 uk_leave_grant_event가 충돌할 수 있어 분리한다.
     * ANNUAL_ 접두사는 연차 조회 쿼리(LIKE 'ANNUAL_%')에 포함되기 위해 필요하다.
     */
    public static final String BELOW_80_MONTHLY = "ANNUAL_BELOW80_MONTHLY";

    private LeaveGrantTypes() {
    }
}
