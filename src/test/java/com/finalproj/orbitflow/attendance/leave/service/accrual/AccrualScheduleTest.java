
package com.finalproj.orbitflow.attendance.leave.service.accrual;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;

class AccrualScheduleTest {

    @Test
    void 가장_최근_정기연차_발생일() {

        LocalDate hire = LocalDate.of(2024, 11, 5);

        assertEquals(
                LocalDate.of(2026, 11, 5),
                AccrualSchedule.latestRegularGrantDate(
                        hire, LocalDate.of(2026, 11, 5)));

        assertEquals(
                LocalDate.of(2026, 11, 5),
                AccrualSchedule.latestRegularGrantDate(
                        hire, LocalDate.of(2027, 11, 4)));

        assertEquals(
                LocalDate.of(2025, 11, 5),
                AccrualSchedule.latestRegularGrantDate(
                        hire, LocalDate.of(2026, 11, 4)));

        assertNull(
                AccrualSchedule.latestRegularGrantDate(
                        hire, LocalDate.of(2025, 11, 4)));

        // 2월 29일 입사자: 평년에는 2월 28일이 기념일
        LocalDate leapHire = LocalDate.of(2024, 2, 29);

        assertEquals(
                LocalDate.of(2025, 2, 28),
                AccrualSchedule.latestRegularGrantDate(
                        leapHire, LocalDate.of(2025, 2, 28)));

        assertEquals(
                LocalDate.of(2027, 2, 28),
                AccrualSchedule.latestRegularGrantDate(
                        leapHire, LocalDate.of(2028, 2, 28)));

        assertEquals(
                LocalDate.of(2028, 2, 29),
                AccrualSchedule.latestRegularGrantDate(
                        leapHire, LocalDate.of(2028, 2, 29)));
    }

    @Test
    void 정기연차_발생일은_1주년_이후_정확한_입사기념일만_인정() {

        LocalDate hire = LocalDate.of(2024, 11, 5);

        assertTrue(AccrualSchedule.isRegularGrantDate(
                hire, LocalDate.of(2025, 11, 5)));
        assertFalse(AccrualSchedule.isRegularGrantDate(
                hire, LocalDate.of(2025, 11, 6)));
        assertFalse(AccrualSchedule.isRegularGrantDate(
                hire, hire));
        assertFalse(AccrualSchedule.isRegularGrantDate(
                null, LocalDate.of(2025, 11, 5)));
    }

    @Test
    void 입사_1년차_범위() {

        LocalDate hire = LocalDate.of(2026, 1, 31);

        assertTrue(AccrualSchedule.isInFirstYear(hire, hire));
        assertTrue(AccrualSchedule.isInFirstYear(
                hire, LocalDate.of(2027, 1, 30)));
        assertFalse(AccrualSchedule.isInFirstYear(
                hire, LocalDate.of(2027, 1, 31)));
        assertFalse(AccrualSchedule.isInFirstYear(
                hire, LocalDate.of(2026, 1, 30)));
        assertFalse(AccrualSchedule.isInFirstYear(
                null, hire));
    }

    @Test
    void 월별_발생일과_평가기간() {

        LocalDate hire = LocalDate.of(2026, 1, 31);

        // 말일 입사: 다음 달 말일로 보정된다.
        assertEquals(LocalDate.of(2026, 2, 28),
                AccrualSchedule.monthlyGrantDate(hire, 1));
        assertEquals(hire,
                AccrualSchedule.monthlyPeriodStart(hire, 1));
        assertEquals(LocalDate.of(2026, 12, 31),
                AccrualSchedule.monthlyGrantDate(hire, 11));

        assertThrows(IllegalArgumentException.class,
                () -> AccrualSchedule.monthlyGrantDate(hire, 12));
    }

    @Test
    void 출근율80퍼센트미만_월별개근_평가구간은_직전1년을_12개월로_빈틈없이_나눈다() {

        LocalDate hire = LocalDate.of(2023, 1, 31);
        LocalDate grantDate = LocalDate.of(2025, 1, 31);

        assertEquals(
                AccrualSchedule.regularPeriodStart(hire, grantDate),
                AccrualSchedule.regularMonthStart(hire, grantDate, 1));

        // 1월 31일 기준 1개월 구간: 2024-01-31 ~ 2024-02-28
        assertEquals(
                LocalDate.of(2024, 2, 28),
                AccrualSchedule.regularMonthEnd(hire, grantDate, 1));

        assertEquals(
                grantDate.minusDays(1),
                AccrualSchedule.regularMonthEnd(hire, grantDate, 12));

        for (int month = 1; month < 12; month++) {
            assertEquals(
                    AccrualSchedule.regularMonthEnd(hire, grantDate, month)
                            .plusDays(1),
                    AccrualSchedule.regularMonthStart(
                            hire, grantDate, month + 1));
        }
    }

    @Test
    void 출근율80퍼센트미만_월별개근_평가구간_2월29일_입사자() {

        LocalDate hire = LocalDate.of(2024, 2, 29);
        LocalDate grantDate = LocalDate.of(2028, 2, 29);

        assertEquals(
                LocalDate.of(2027, 2, 28),
                AccrualSchedule.regularMonthStart(hire, grantDate, 1));

        // 평가 기간 마지막 날(2028-02-28)까지 빠짐없이 포함
        assertEquals(
                LocalDate.of(2028, 2, 28),
                AccrualSchedule.regularMonthEnd(hire, grantDate, 12));
    }

    @Test
    void 출근율80퍼센트미만_월별개근_평가구간_잘못된_입력() {

        LocalDate hire = LocalDate.of(2024, 3, 10);
        LocalDate grantDate = LocalDate.of(2025, 3, 10);

        assertThrows(IllegalArgumentException.class,
                () -> AccrualSchedule.regularMonthStart(hire, grantDate, 0));

        assertThrows(IllegalArgumentException.class,
                () -> AccrualSchedule.regularMonthEnd(hire, grantDate, 13));

        // 기념일이 아닌 날
        assertThrows(IllegalArgumentException.class,
                () -> AccrualSchedule.regularMonthStart(
                        hire, LocalDate.of(2025, 3, 11), 1));
    }
}
