
package com.finalproj.orbitflow.attendance.leave.service.accrual;

import com.finalproj.orbitflow.attendance.leave.enums.MonthlyAttendanceResult;
import com.finalproj.orbitflow.attendance.leave.service.AnnualAttendanceService;
import com.finalproj.orbitflow.attendance.leave.service.MonthlyAttendanceService;
import com.finalproj.orbitflow.global.exception.NotFoundException;
import com.finalproj.orbitflow.hr.employee.entity.Employee;
import com.finalproj.orbitflow.hr.employee.enums.EmployeeStatus;
import com.finalproj.orbitflow.hr.employee.repository.EmployeeRepository;
import com.finalproj.orbitflow.attendance.leave.repository.LeaveGrantRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Objects;

/**
 * 입사 1주년 이후 정기 연차 발생 (직원 1명 단위).
 *
 * 적용 대상:
 * - 재직 중인 입사 1년 이상 사원
 * - 정확한 입사 기념일을 발생일로 사용
 * - 직전 1년간 출근율 80% 이상
 *
 * 출근율 80% 미만이면 (근로기준법 제60조 제2항)
 * 직전 1년을 12개의 1개월 구간으로 나눠 개근한 달마다 1일을,
 * 입사 기념일에 한 건(BELOW_80_MONTHLY)으로 지급한다.
 * 사용 기한은 정기 연차와 같다.
 *
 * 한 해에는 정기 연차와 80% 미만 월별 개근 연차 중 하나만 지급한다.
 * 80% 미만 월별 개근 연차를 지급한 뒤 근태 정정으로 출근율이
 * 80% 이상이 되면 정기 연차를 자동 지급하지 않고 경고 로그만 남긴다
 * (수동 조정 대상).
 *
 * 연간 근태 집계는 AnnualAttendanceService,
 * 월별 개근 판정은 MonthlyAttendanceService,
 * 출근율·부여 일수 판단은 AnnualLeaveAccrualPolicy,
 * 저장은 LeaveGrantWriter가 담당한다.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class RegularLeaveAccrualService {

    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");

    private final EmployeeRepository employeeRepository;
    private final LeaveGrantRepository leaveGrantRepository;
    private final AnnualAttendanceService annualAttendanceService;
    private final AnnualLeaveAccrualPolicy annualLeaveAccrualPolicy;
    private final MonthlyAttendanceService monthlyAttendanceService;
    private final LeaveGrantWriter leaveGrantWriter;

    @Transactional
    public void grantRegularAnnualLeave(
            Long employeeId,
            LocalDate grantDate
    ) {
        Objects.requireNonNull(employeeId, "사원 ID가 없습니다.");
        Objects.requireNonNull(grantDate, "정기 연차 발생일이 없습니다.");

        Employee employee = employeeRepository.findById(employeeId)
                .orElseThrow(() ->
                        new NotFoundException("사원을 찾을 수 없습니다.")
                );

        if (employee.getStatus() != EmployeeStatus.ACTIVE) {
            return;
        }

        LocalDate hireDate = employee.getHireDate();

        if (hireDate == null) {
            log.warn("[정기 연차] 입사일 누락 - employeeId={}", employeeId);
            return;
        }

        // 미래 발생일에 대한 선지급 차단
        if (grantDate.isAfter(LocalDate.now(KOREA))) {
            throw new IllegalArgumentException(
                    "미래 날짜의 정기 연차는 지급할 수 없습니다."
            );
        }

        if (!AccrualSchedule.isRegularGrantDate(hireDate, grantDate)) {
            throw new IllegalArgumentException(
                    "정기 연차 발생일은 입사 1주년 이후의 "
                            + "정확한 입사 기념일이어야 합니다."
            );
        }

        // 같은 직원, 같은 유형, 같은 발생일의 중복 지급 방지
        if (leaveGrantRepository.existsByEmployeeIdAndGrantTypeAndGrantDate(
                employeeId,
                LeaveGrantTypes.REGULAR,
                grantDate
        )) {
            // 배치가 다음 기념일 전까지 매일 재시도하므로 정상 경로다.
            log.debug(
                    "[정기 연차] 이미 부여됨 - employeeId={}, grantDate={}",
                    employeeId,
                    grantDate
            );
            return;
        }

        Long companyId = employee.getCompany().getId();

        // 직전 1년의 실제 연간 근태 집계
        AnnualAttendanceService.AnnualAttendanceSummary summary =
                annualAttendanceService.evaluate(
                        companyId,
                        employeeId,
                        AccrualSchedule.regularPeriodStart(hireDate, grantDate),
                        grantDate.minusDays(1)
                );

        // 80% 출근율 및 근속연수별 발생 일수 계산
        AnnualLeaveAccrualPolicy.Decision decision =
                annualLeaveAccrualPolicy.evaluate(
                        hireDate,
                        grantDate,
                        summary.scheduledDays(),
                        summary.attendedDays(),
                        summary.undeterminedDays()
                );

        switch (decision.status()) {

            case UNDETERMINED -> {
                // 근태 미확정: 지급 보류 (다음 배치에서 재평가)
                log.info(
                        "[정기 연차 보류] 근태 미확정 - employeeId={}, date={}, "
                                + "undeterminedDays={}",
                        employeeId,
                        grantDate,
                        summary.undeterminedDays()
                );
            }

            case BELOW_80_PERCENT -> {
                // 80% 미만: 정기 연차(15일 이상) 대신 월별 개근 연차
                log.info(
                        "[정기 연차 미부여] 출근율 80% 미만 - "
                                + "employeeId={}, date={}, attended={}, scheduled={}",
                        employeeId,
                        grantDate,
                        summary.attendedDays(),
                        summary.scheduledDays()
                );

                grantBelow80MonthlyLeave(
                        companyId,
                        employeeId,
                        hireDate,
                        grantDate
                );
            }

            case ELIGIBLE -> {
                if (below80MonthlyLeaveGranted(employeeId, grantDate)) {
                    // 80% 미만으로 월별 개근 연차를 이미 지급한 뒤
                    // 근태 정정으로 80% 이상이 된 경우: 이중 지급 방지
                    log.warn(
                            "[정기 연차 보류] 80% 미만 월별 개근 연차가 이미 "
                                    + "지급되었으나 현재 출근율은 80% 이상 - "
                                    + "수동 조정 필요. employeeId={}, date={}, "
                                    + "attended={}, scheduled={}",
                            employeeId,
                            grantDate,
                            summary.attendedDays(),
                            summary.scheduledDays()
                    );
                    return;
                }

                leaveGrantWriter.grant(
                        companyId,
                        employeeId,
                        grantDate,
                        BigDecimal.valueOf(decision.grantDays()),
                        LeaveGrantTypes.REGULAR,
                        AccrualSchedule.regularExpirationDate(grantDate)
                );

                log.info(
                        "[정기 연차 부여 완료] employeeId={}, grantDate={}, "
                                + "yearsOfService={}, grantDays={}",
                        employeeId,
                        grantDate,
                        decision.yearsOfService(),
                        decision.grantDays()
                );
            }
        }
    }

    /**
     * 출근율 80% 미만 직원의 월별 개근 연차 (근로기준법 제60조 제2항).
     *
     * 직전 1년의 12개 1개월 구간을 각각 개근 평가하고,
     * 개근한 달 수만큼의 일수를 입사 기념일에 한 건으로 지급한다.
     *
     * 미확정 달이 하나라도 있으면 전체를 보류하고 다음 배치에서
     * 재평가한다. 개근한 달이 없으면 지급하지 않는다.
     */
    private void grantBelow80MonthlyLeave(
            Long companyId,
            Long employeeId,
            LocalDate hireDate,
            LocalDate grantDate
    ) {
        if (below80MonthlyLeaveGranted(employeeId, grantDate)) {
            // 배치가 다음 기념일 전까지 매일 재시도하므로 정상 경로다.
            log.debug(
                    "[80% 미만 월별 연차] 이미 부여됨 - employeeId={}, grantDate={}",
                    employeeId,
                    grantDate
            );
            return;
        }

        int perfectMonths = 0;

        for (int month = 1;
             month <= AccrualSchedule.REGULAR_PERIOD_MONTHS;
             month++) {

            MonthlyAttendanceResult result =
                    monthlyAttendanceService.evaluate(
                            companyId,
                            employeeId,
                            AccrualSchedule.regularMonthStart(
                                    hireDate, grantDate, month),
                            AccrualSchedule.regularMonthEnd(
                                    hireDate, grantDate, month)
                    );

            switch (result) {
                case PERFECT -> perfectMonths++;
                case NOT_PERFECT -> {
                }
                case UNDETERMINED -> {
                    log.info(
                            "[80% 미만 월별 연차 보류] 근태 미확정 - "
                                    + "employeeId={}, date={}, month={}",
                            employeeId,
                            grantDate,
                            month
                    );
                    return;
                }
            }
        }

        if (perfectMonths == 0) {
            log.info(
                    "[80% 미만 월별 연차 미부여] 개근한 달 없음 - "
                            + "employeeId={}, date={}",
                    employeeId,
                    grantDate
            );
            return;
        }

        leaveGrantWriter.grant(
                companyId,
                employeeId,
                grantDate,
                BigDecimal.valueOf(perfectMonths),
                LeaveGrantTypes.BELOW_80_MONTHLY,
                AccrualSchedule.regularExpirationDate(grantDate)
        );

        log.info(
                "[80% 미만 월별 연차 부여 완료] employeeId={}, grantDate={}, "
                        + "perfectMonths={}",
                employeeId,
                grantDate,
                perfectMonths
        );
    }

    private boolean below80MonthlyLeaveGranted(
            Long employeeId,
            LocalDate grantDate
    ) {
        return leaveGrantRepository.existsByEmployeeIdAndGrantTypeAndGrantDate(
                employeeId,
                LeaveGrantTypes.BELOW_80_MONTHLY,
                grantDate
        );
    }
}
