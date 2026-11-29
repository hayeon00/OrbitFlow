package com.finalproj.orbitflow.chatbot.eval.chunking;

import com.finalproj.orbitflow.attendance.leave.service.accrual.AccrualSchedule;
import com.finalproj.orbitflow.attendance.leave.service.accrual.AnnualLeaveAccrualPolicy;
import com.finalproj.orbitflow.auth.service.AuthService;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 사용자 매뉴얼의 수치·표가 실제 코드와 같은지 대조한다 (외부 의존성 없음, 기본 빌드에서 실행).
 *
 * 매뉴얼은 챗봇 평가의 정답 근거이므로, 코드가 바뀌어 매뉴얼과 어긋나면 이 테스트가 먼저 실패해야 한다.
 */
class ManualFactConsistencyTest {

    private final String manual = read(EvalSupport.MANUAL_MD);
    private final AnnualLeaveAccrualPolicy policy = new AnnualLeaveAccrualPolicy();

    @Test
    void 정기연차_일수표가_발생일수_계산과_같다() {
        String section = between(manual, "발생 일수\n", "정기 연차의 사용 기한은");
        Matcher m = Pattern.compile("\\|\\s*(\\d+)년( 이상)?\\s*\\|\\s*(\\d+)일\\s*\\|").matcher(section);
        int rows = 0;
        LocalDate hire = LocalDate.of(2000, 1, 1);
        while (m.find()) {
            int years = Integer.parseInt(m.group(1));
            int days = Integer.parseInt(m.group(3));
            for (int y : m.group(2) != null ? new int[]{years, years + 5, years + 20} : new int[]{years}) {
                var d = policy.evaluate(hire, hire.plusYears(y), 250, 250, 0);
                assertThat(d.grantDays()).as("근속 %d년", y).isEqualTo(days);
            }
            rows++;
        }
        assertThat(rows).isGreaterThanOrEqualTo(10);
    }

    @Test
    void 출근율_80퍼센트_경계_예시가_맞다() {
        assertThat(manual).contains("소정근로일 250일이면 출근일 200일 이상");
        LocalDate hire = LocalDate.of(2020, 3, 15);
        LocalDate grant = hire.plusYears(1);
        assertThat(policy.evaluate(hire, grant, 250, 200, 0).status())
                .isEqualTo(AnnualLeaveAccrualPolicy.Status.ELIGIBLE);
        assertThat(policy.evaluate(hire, grant, 250, 199, 0).status())
                .isEqualTo(AnnualLeaveAccrualPolicy.Status.BELOW_80_PERCENT);
        assertThat(policy.evaluate(hire, grant, 250, 249, 1).status())
                .isEqualTo(AnnualLeaveAccrualPolicy.Status.UNDETERMINED);
    }

    @Test
    void 월별_연차_날짜_예시가_맞다() {
        assertThat(manual).contains("최대 11번 평가");
        assertThat(AccrualSchedule.MONTHLY_GRANT_COUNT).isEqualTo(11);
        LocalDate hire = LocalDate.of(2026, 3, 15);
        // "3월 15일 입사자의 첫 번째 평가 기간은 3월 15일부터 4월 14일까지이고, 4월 15일에 1일이 발생"
        assertThat(manual).contains("3월 15일부터 4월 14일까지이고, 4월 15일에 1일이 발생");
        assertThat(AccrualSchedule.monthlyPeriodStart(hire, 1)).isEqualTo(LocalDate.of(2026, 3, 15));
        assertThat(AccrualSchedule.monthlyGrantDate(hire, 1)).isEqualTo(LocalDate.of(2026, 4, 15));
        // "3월 15일 입사자라면 다음 해 3월 14일"
        assertThat(manual).contains("3월 15일 입사자라면 다음 해 3월 14일");
        assertThat(AccrualSchedule.firstYearEnd(hire)).isEqualTo(LocalDate.of(2027, 3, 14));
    }

    @Test
    void 정기_연차_사용기한_예시가_맞다() {
        assertThat(manual).contains("2026년 3월 15일에 발생한 연차는 2027년 3월 14일까지");
        assertThat(AccrualSchedule.regularExpirationDate(LocalDate.of(2026, 3, 15)))
                .isEqualTo(LocalDate.of(2027, 3, 14));
    }

    @Test
    void 휴가_유형표가_시드_데이터와_같다() throws Exception {
        String sql = Files.readString(Path.of("sql/insert.sql"));
        String seed = between(sql, "INSERT INTO leave_type", ";");
        Matcher s = Pattern.compile("\\('([^']+)',\\s*(\\d),\\s*'[A-Z_]+',\\s*'[^']*',\\s*([\\d.]+)").matcher(seed);
        Map<String, String[]> fromSql = new LinkedHashMap<>();
        while (s.find()) fromSql.put(s.group(1), new String[]{s.group(2), s.group(3)});
        assertThat(fromSql).hasSize(11);

        String table = between(manual, "### 8.2 휴가 유형", "미차감 휴가는");
        Matcher t = Pattern.compile("\\|\\s*([가-힣]+)\\s*\\|\\s*(차감|미차감)\\s*\\|\\s*([^|]+)\\|").matcher(table);
        Map<String, String[]> fromManual = new LinkedHashMap<>();
        while (t.find()) fromManual.put(t.group(1), new String[]{t.group(2), t.group(3).trim()});
        assertThat(fromManual.keySet()).containsExactlyInAnyOrderElementsOf(fromSql.keySet());

        fromSql.forEach((name, v) -> {
            String[] mv = fromManual.get(name);
            boolean countable = v[0].equals("1");
            assertThat(mv[0]).as(name).isEqualTo(countable ? "차감" : "미차감");
            if (countable) {
                BigDecimal unit = new BigDecimal(v[1]).stripTrailingZeros();
                assertThat(mv[1]).as(name).isEqualTo(unit.toPlainString() + "일");
            }
        });
    }

    @Test
    void 세션_유지시간과_만료_안내시점이_맞다() throws Exception {
        Field f = AuthService.class.getDeclaredField("REFRESH_TOKEN_TTL_SECONDS");
        f.setAccessible(true);
        assertThat(f.getLong(null)).isEqualTo(20L * 60 * 60);
        assertThat(manual).contains("최대 20시간");
        String js = read(Path.of("src/main/resources/static/js/common.js"));
        assertThat(js).contains("WARNING_BEFORE_MS = 1 * 60 * 1000");
        assertThat(manual).contains("만료 1분 전");
    }

    @Test
    void 화면_제한값이_맞다() {
        String build = read(Path.of("src/main/resources/static/js/admin-form-template/build-structure.js"));
        assertThat(build).contains("TABLE_COLUMN_MAX = 10");
        assertThat(manual).contains("표의 열은 최대 10개");
        String upload = read(Path.of("src/main/resources/static/js/admin-chatbot/chatbot-manual.js"));
        assertThat(upload).contains("10 * 1024 * 1024");
        assertThat(manual).contains("| 파일 크기 | 최대 10MB |");
        String svc = read(Path.of("src/main/java/com/finalproj/orbitflow/chatbot/manual/service/ManualDocumentProcessor.java")); // 업로드·백필 공용 파싱
        assertThat(svc).contains("List.of(\".txt\", \".pdf\", \".doc\")");
        String email = read(Path.of("src/main/java/com/finalproj/orbitflow/email/service/EmailVerificationService.java"));
        assertThat(email).contains("ACTIVATE_ACCOUNT, 30)").contains("RESET_PASSWORD, 15)");
        assertThat(manual).contains("발송 후 30분 동안만 유효").contains("발송 후 15분 동안 유효");
    }

    private static String between(String s, String from, String to) {
        int a = s.indexOf(from);
        assertThat(a).as("marker " + from).isGreaterThanOrEqualTo(0);
        int b = s.indexOf(to, a + from.length());
        assertThat(b).as("marker " + to).isGreaterThan(a);
        return s.substring(a, b);
    }

    private static String read(Path p) {
        try {
            return Files.readString(p);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
