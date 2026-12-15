package jp.numajo.fgroup.shift.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.TestConstructor.AutowireMode;
import org.springframework.transaction.annotation.Transactional;

import jp.numajo.fgroup.shift.constant.Role;
import jp.numajo.fgroup.shift.dto.WageDayRow;
import jp.numajo.fgroup.shift.dto.WagePageView;
import jp.numajo.fgroup.shift.entity.User;
import jp.numajo.fgroup.shift.exception.ResourceNotFoundException;
import jp.numajo.fgroup.shift.repository.ShiftAssignmentRepository;
import jp.numajo.fgroup.shift.repository.ShiftPeriodRepository;
import jp.numajo.fgroup.shift.repository.StaffWageRepository;
import jp.numajo.fgroup.shift.repository.UserRepository;
import lombok.RequiredArgsConstructor;

/**
 * WageService の DB を使うテスト（20-SB-07 3.1〜3.4、7章 No.5〜12・18・19、97_テスト計画書 4.1）。
 *
 * <p>
 * shift_test の DB と本物のリポジトリを使い、今の日時だけ固定した Clock で WageService を作る。
 * 起動時に BT-01 が今の日付のまわりに募集期間を作るので、テストの期間は重ならない 2099年にする。
 * 「今日」は 2099-12-08（火）。既定の支払月は 2099-12（締め期間 11/16〜12/15）。
 * </p>
 *
 * <pre>
 * getPage の判定                         | 真のテスト                         | 偽のテスト
 * 時給がない（hourlyWage == null）         | 時給がない日_0円で未設定             | ほかのすべて
 * 終わった割当だけ（isFinished）            | 締め期間の境目（11/16）             | 締め期間の境目（12/15）
 * 月間目標がある（外周＝目標）              | 月間目標あり_大きい・小さい          | 締め期間の境目（外周＝見込）
 * base == 0                              | シフトも目標もない                   | ほかのすべて
 * 前・次が見られる範囲                      | 締め期間の境目                      | 範囲の端
 * hasUnpublished：期間が2つない／公開でない | 期間が1つだけ／公開前の期間がある     | 締め期間の境目（2つとも公開）
 * </pre>
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
@RequiredArgsConstructor
@TestConstructor(autowireMode = AutowireMode.ALL)
class WageServiceTests {

    private static final ZoneId TOKYO = ZoneId.of("Asia/Tokyo");
    private static final YearMonth PAY_MONTH = YearMonth.of(2099, 12);

    private final ShiftAssignmentRepository shiftAssignmentRepository;
    private final ShiftPeriodRepository shiftPeriodRepository;
    private final StaffWageRepository staffWageRepository;
    private final UserRepository userRepository;
    private final StoreSettingService storeSettingService;
    private final JdbcTemplate jdbcTemplate;

    @PersistenceContext
    private EntityManager entityManager;

    private Long staffId;

    @BeforeEach
    void setUp() {
        User u = new User();
        u.setLoginId("wgstaff");
        u.setPasswordHash("x");
        u.setName("給料さん");
        u.setRole(Role.STAFF);
        u.setActive(true);
        u.setMustChangePassword(false);
        staffId = userRepository.save(u).getId();
        jdbcTemplate.update("UPDATE store_settings SET overtime_premium_percent = 25, night_premium_percent = 25");
    }

    // ---------------------------------------------------------------- 準備

    private WageService service(String now) {
        Clock clock = Clock.fixed(LocalDateTime.parse(now).atZone(TOKYO).toInstant(), TOKYO);
        return new WageService(shiftAssignmentRepository, shiftPeriodRepository, staffWageRepository, userRepository,
                storeSettingService, clock);
    }

    /** 今日 2099-12-08 13:00 の WageService。 */
    private WageService service() {
        return service("2099-12-08T13:00:00");
    }

    private Long period(String start, String end, String status) {
        jdbcTemplate.update("INSERT INTO shift_periods (start_date, end_date, deadline_at, status) VALUES (?, ?, ?, ?)",
                start, end, LocalDate.parse(start).minusDays(10) + " 23:59:00", status);
        return jdbcTemplate.queryForObject("SELECT id FROM shift_periods WHERE start_date = ?", Long.class, start);
    }

    /** 締め期間（11/16〜12/15）にかかる2つの募集期間を、両方とも公開済みで作る。[0]＝11/16〜、[1]＝12/1〜 */
    private Long[] publishedPeriods() {
        return new Long[] { period("2099-11-16", "2099-11-30", "PUBLISHED"),
                period("2099-12-01", "2099-12-15", "PUBLISHED") };
    }

    private void assignment(Long periodId, String date, Integer slotId, String start, String end, String status) {
        jdbcTemplate.update("INSERT INTO shift_assignments (period_id, user_id, work_date, slot_id, start_time, "
                + "end_time, status) VALUES (?, ?, ?, ?, ?, ?, ?)", periodId, staffId, date, slotId, start, end,
                status);
    }

    /** 月間目標を DB に直接入れ、キャッシュしているユーザーを捨てる（getPage で読み直すため）。 */
    private void goal(int monthlyGoal) {
        entityManager.flush();
        jdbcTemplate.update("UPDATE users SET monthly_goal = ? WHERE id = ?", monthlyGoal, staffId);
        entityManager.clear();
    }

    private void dayShift(Long periodId, String date) {
        assignment(periodId, date, 1, "08:00", "17:00", "ASSIGNED");
    }

    private void wage(String start, String end, int hourlyWage) {
        jdbcTemplate.update("INSERT INTO staff_wages (user_id, start_date, end_date, hourly_wage) VALUES (?, ?, ?, ?)",
                staffId, start, end, hourlyWage);
    }

    // ---------------------------------------------------------------- No.6 締め期間の境目・表示の文字

    @Test
    void 締め期間の境目_11月16日から12月15日だけ入り_表示の文字が設計どおり() {
        Long early = period("2099-11-01", "2099-11-15", "PUBLISHED");
        Long[] p = publishedPeriods();
        Long late = period("2099-12-16", "2099-12-31", "PUBLISHED");
        dayShift(early, "2099-11-15");
        dayShift(p[0], "2099-11-16");
        dayShift(p[1], "2099-12-15");
        dayShift(late, "2099-12-16");
        wage("2099-01-01", null, 1000);

        WagePageView page = service().getPage(staffId, PAY_MONTH);

        assertThat(page.days()).extracting(WageDayRow::workDate)
                .containsExactly(LocalDate.of(2099, 11, 16), LocalDate.of(2099, 12, 15));
        assertThat(page.titleLabel()).isEqualTo("2099年12月25日払い");
        assertThat(page.rangeLabel()).isEqualTo("（11/16〜12/15）");
        assertThat(page.payDate()).isEqualTo(LocalDate.of(2099, 12, 25));
        assertThat(page.prevPayMonth()).isEqualTo(YearMonth.of(2099, 11));
        assertThat(page.nextPayMonth()).isEqualTo(YearMonth.of(2100, 1));
        // 11/16 は終わり、12/15 はまだ。目標がないので外周は見込
        assertThat(page.earnedAmount()).isEqualTo(8000);
        assertThat(page.expectedAmount()).isEqualTo(16000);
        assertThat(page.earnedPercent()).isEqualTo(50);
        assertThat(page.expectedPercent()).isEqualTo(100);
        assertThat(page.chartLabel()).isEqualTo("今日までの給料 8,000円、給料見込 16,000円");
        assertThat(page.workLabel()).isEqualTo("16時間00分");
        assertThat(page.overtimeLabel()).isEqualTo("0時間00分");
        assertThat(page.monthlyGoalLabel()).isEqualTo("未設定");
        assertThat(page.unsetWageDays()).isZero();
        assertThat(page.hasUnpublished()).isFalse();
        assertThat(page.days().get(0)).extracting(WageDayRow::workDateLabel, WageDayRow::shiftLabel,
                WageDayRow::workLabel, WageDayRow::overtimeLabel, WageDayRow::nightLabel,
                WageDayRow::hourlyWageLabel, WageDayRow::amountLabel, WageDayRow::finished)
                .containsExactly("11/16(月)", "☀日勤", "8時間00分", "－", "－", "1,000円", "8,000円", true);
        assertThat(page.days().get(1).finished()).isFalse();
    }

    // ---------------------------------------------------------------- No.5 欠勤・公開前、No.19 I1702

    @Test
    void 欠勤と公開前の期間の割当は入らず_公開前の期間があればhasUnpublished() {
        Long first = period("2099-11-16", "2099-11-30", "PUBLISHED");
        Long second = period("2099-12-01", "2099-12-15", "CLOSED");
        dayShift(first, "2099-11-17");
        assignment(first, "2099-11-20", 1, "08:00", "17:00", "ABSENT");
        dayShift(second, "2099-12-02");
        wage("2099-01-01", null, 1000);

        WagePageView page = service().getPage(staffId, PAY_MONTH);

        assertThat(page.days()).extracting(WageDayRow::workDate).containsExactly(LocalDate.of(2099, 11, 17));
        assertThat(page.expectedAmount()).isEqualTo(8000);
        assertThat(page.hasUnpublished()).isTrue();
    }

    @Test
    void 締め期間の募集期間が1つしかない_hasUnpublished() {
        Long first = period("2099-11-16", "2099-11-30", "PUBLISHED");
        dayShift(first, "2099-11-17");
        wage("2099-01-01", null, 1000);

        assertThat(service().getPage(staffId, PAY_MONTH).hasUnpublished()).isTrue();
    }

    // ---------------------------------------------------------------- No.7 時給が変わる、No.8 時給がない

    @Test
    void 期間の途中で時給が変わる_11月30日までは前の時給で12月1日からは新しい時給() {
        Long[] p = publishedPeriods();
        dayShift(p[0], "2099-11-30");
        dayShift(p[1], "2099-12-01");
        wage("2099-01-01", "2099-11-30", 1000);
        wage("2099-12-01", null, 1100);

        WagePageView page = service().getPage(staffId, PAY_MONTH);

        assertThat(page.days()).extracting(WageDayRow::hourlyWage, WageDayRow::amount)
                .containsExactly(tuple(1000, 8000L), tuple(1100, 8800L));
        assertThat(page.expectedAmount()).isEqualTo(16800);
    }

    @Test
    void 時給がない日_その日は0円で未設定と数えW1701の日数になる() {
        Long[] p = publishedPeriods();
        dayShift(p[0], "2099-11-30");
        dayShift(p[1], "2099-12-01");
        dayShift(p[1], "2099-12-02");
        wage("2099-12-02", null, 1000);

        WagePageView page = service().getPage(staffId, PAY_MONTH);

        assertThat(page.days()).extracting(WageDayRow::hourlyWage, WageDayRow::hourlyWageLabel, WageDayRow::amount)
                .containsExactly(tuple(null, "未設定", 0L), tuple(null, "未設定", 0L), tuple(1000, "1,000円", 8000L));
        assertThat(page.unsetWageDays()).isEqualTo(2);
        assertThat(page.expectedAmount()).isEqualTo(8000);
        // 時給のない日は今日までの給料にも入らない
        assertThat(page.earnedAmount()).isEqualTo(8000);
    }

    // ---------------------------------------------------------------- No.9・10 今日まで

    @Test
    void 今日の日勤は終わり夕勤はまだ_今日までは日勤だけで残業0_見込は残業300分() {
        Long[] p = publishedPeriods();
        dayShift(p[1], "2099-12-08");
        assignment(p[1], "2099-12-08", 2, "17:00", "22:00", "ASSIGNED");
        wage("2099-01-01", null, 1000);

        WagePageView page = service("2099-12-08T18:00:00").getPage(staffId, PAY_MONTH);

        assertThat(page.earnedAmount()).isEqualTo(8000);
        assertThat(page.expectedAmount()).isEqualTo(14250);
        assertThat(page.days().get(0)).extracting(WageDayRow::shiftLabel, WageDayRow::overtimeMinutes,
                WageDayRow::overtimeLabel, WageDayRow::finished)
                .containsExactly("☀日勤・☾夕勤", 300, "5時間00分", false);
    }

    @Test
    void 今日の割当の終了時刻ちょうど_今日までに入る() {
        Long[] p = publishedPeriods();
        dayShift(p[1], "2099-12-08");
        wage("2099-01-01", null, 1000);

        assertThat(service("2099-12-08T16:59:00").getPage(staffId, PAY_MONTH).earnedAmount()).isZero();
        assertThat(service("2099-12-08T17:00:00").getPage(staffId, PAY_MONTH).earnedAmount()).isEqualTo(8000);
        assertThat(service("2099-12-08T17:01:00").getPage(staffId, PAY_MONTH).earnedAmount()).isEqualTo(8000);
    }

    // ---------------------------------------------------------------- 時間指定の表示

    @Test
    void 時間指定の割当_シフトは時間指定と時間帯で出る() {
        Long[] p = publishedPeriods();
        assignment(p[1], "2099-12-01", null, "13:00", "22:00", "ASSIGNED");
        wage("2099-01-01", null, 1000);

        WageDayRow row = service().getPage(staffId, PAY_MONTH).days().get(0);

        assertThat(row.shiftLabel()).isEqualTo("時間指定 13:00〜22:00");
        assertThat(row.amount()).isEqualTo(9250);
        assertThat(row.overtimeLabel()).isEqualTo("1時間00分");
    }

    // ---------------------------------------------------------------- No.11・12 円グラフ

    @Test
    void 月間目標が見込より大きい_外周は目標() {
        Long[] p = publishedPeriods();
        dayShift(p[0], "2099-11-16");
        dayShift(p[1], "2099-12-15");
        wage("2099-01-01", null, 1000);
        goal(50000);

        WagePageView page = service().getPage(staffId, PAY_MONTH);

        assertThat(page.monthlyGoal()).isEqualTo(50000);
        assertThat(page.monthlyGoalLabel()).isEqualTo("50,000円");
        assertThat(page.earnedPercent()).isEqualTo(16);
        assertThat(page.expectedPercent()).isEqualTo(32);
    }

    @Test
    void 月間目標が見込より小さい_100パーセントを超えない() {
        Long[] p = publishedPeriods();
        dayShift(p[0], "2099-11-16");
        dayShift(p[1], "2099-12-15");
        wage("2099-01-01", null, 1000);
        goal(10000);

        WagePageView page = service().getPage(staffId, PAY_MONTH);

        assertThat(page.earnedPercent()).isEqualTo(80);
        assertThat(page.expectedPercent()).isEqualTo(100);
    }

    @Test
    void シフトも目標もない_割合は0で内訳は空() {
        publishedPeriods();

        WagePageView page = service().getPage(staffId, PAY_MONTH);

        assertThat(page.days()).isEmpty();
        assertThat(page.earnedPercent()).isZero();
        assertThat(page.expectedPercent()).isZero();
        assertThat(page.expectedAmountLabel()).isEqualTo("0円");
        assertThat(page.workLabel()).isEqualTo("0時間00分");
    }

    // ---------------------------------------------------------------- No.18 割増率

    @Test
    void 残業の割増率を30にする_残業の金額が変わる() {
        Long[] p = publishedPeriods();
        dayShift(p[1], "2099-12-01");
        assignment(p[1], "2099-12-01", 2, "17:00", "22:00", "ASSIGNED");
        wage("2099-01-01", null, 1000);
        jdbcTemplate.update("UPDATE store_settings SET overtime_premium_percent = 30");

        // 1,000 ×（780×100 ＋ 300×30）÷ 6,000 ＝ 14,500
        assertThat(service().getPage(staffId, PAY_MONTH).expectedAmount()).isEqualTo(14500);
    }

    // ---------------------------------------------------------------- No.16 前・次

    @Test
    void 範囲の端_12か月前は前がなく1か月後は次がない() {
        WageService service = service();

        WagePageView oldest = service.getPage(staffId, YearMonth.of(2098, 12));
        WagePageView newest = service.getPage(staffId, YearMonth.of(2100, 1));

        assertThat(oldest.prevPayMonth()).isNull();
        assertThat(oldest.nextPayMonth()).isEqualTo(YearMonth.of(2099, 1));
        assertThat(newest.prevPayMonth()).isEqualTo(YearMonth.of(2099, 12));
        assertThat(newest.nextPayMonth()).isNull();
    }

    // ---------------------------------------------------------------- saveGoal・ユーザーなし

    @Test
    void saveGoal_値なら保存し_nullなら消す() {
        WageService service = service();

        service.saveGoal(staffId, 50000);
        userRepository.flush();
        assertThat(jdbcTemplate.queryForObject("SELECT monthly_goal FROM users WHERE id = ?", Integer.class,
                staffId)).isEqualTo(50000);

        service.saveGoal(staffId, null);
        userRepository.flush();
        assertThat(jdbcTemplate.queryForObject("SELECT monthly_goal FROM users WHERE id = ?", Integer.class,
                staffId)).isNull();
    }

    @Test
    void ユーザーがいない_saveGoalもgetPageもResourceNotFoundException() {
        WageService service = service();

        assertThatThrownBy(() -> service.saveGoal(-1L, 1000)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.getPage(-1L, PAY_MONTH)).isInstanceOf(ResourceNotFoundException.class);
    }
}
