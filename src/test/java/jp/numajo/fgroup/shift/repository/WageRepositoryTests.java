package jp.numajo.fgroup.shift.repository;

import static org.assertj.core.api.Assertions.*;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.TestConstructor.AutowireMode;
import org.springframework.transaction.annotation.Transactional;

import jp.numajo.fgroup.shift.constant.AssignmentStatus;
import jp.numajo.fgroup.shift.constant.PeriodStatus;
import jp.numajo.fgroup.shift.constant.Role;
import jp.numajo.fgroup.shift.constant.SlotIds;
import jp.numajo.fgroup.shift.entity.ShiftAssignment;
import jp.numajo.fgroup.shift.entity.ShiftPeriod;
import jp.numajo.fgroup.shift.entity.Slot;
import jp.numajo.fgroup.shift.entity.StaffWage;
import jp.numajo.fgroup.shift.entity.StoreSetting;
import jp.numajo.fgroup.shift.entity.User;
import lombok.RequiredArgsConstructor;

/**
 * 給料の計算の共通部分（V3__add_wage.sql・StaffWageRepository・ShiftAssignmentRepository#findPublishedAssignedBetween）の
 * 統合テスト（97_テスト計画書 4.1、30-03 第1.4版、40_DB設計書 第1.3版）。
 *
 * <p>
 * shift_test のDBに実際にSQLを流す。@Query の WHERE の条件は、1つずつ偽にした場合とすべて真の場合を確かめる
 * （判定条件網羅・条件網羅・複数条件網羅。AND の条件はどれか1つが偽なら行が出ない）。
 * </p>
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
@RequiredArgsConstructor
@TestConstructor(autowireMode = AutowireMode.ALL)
class WageRepositoryTests {

    private static final LocalDate FROM = LocalDate.of(2026, 11, 16);
    private static final LocalDate TO = LocalDate.of(2026, 12, 15);

    private final UserRepository userRepository;
    private final ShiftAssignmentRepository assignmentRepository;
    private final StaffWageRepository staffWageRepository;
    private final StoreSettingRepository storeSettingRepository;
    private final JdbcTemplate jdbcTemplate;

    @PersistenceContext
    private EntityManager entityManager;

    // ---------- V3__add_wage.sql と entity ----------

    @Test
    void V3を流した直後_割増率は残業も深夜も25() {
        StoreSetting setting = storeSettingRepository.findById((byte) 1).orElseThrow();

        assertThat(setting.getOvertimePremiumPercent()).isEqualTo(25);
        assertThat(setting.getNightPremiumPercent()).isEqualTo(25);
    }

    @Test
    void 割増率_25と100は入り_24と101は入らない() {
        jdbcTemplate.update("UPDATE store_settings SET overtime_premium_percent = 100, night_premium_percent = 25");

        assertThatThrownBy(() -> jdbcTemplate.update("UPDATE store_settings SET overtime_premium_percent = 24"))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("Check constraint");
        assertThatThrownBy(() -> jdbcTemplate.update("UPDATE store_settings SET overtime_premium_percent = 101"))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("Check constraint");
        assertThatThrownBy(() -> jdbcTemplate.update("UPDATE store_settings SET night_premium_percent = 24"))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("Check constraint");
        assertThatThrownBy(() -> jdbcTemplate.update("UPDATE store_settings SET night_premium_percent = 101"))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("Check constraint");
    }

    @Test
    void 月間目標_nullと1と9999999は入り_0と10000000は入らない() {
        User staff = saveUser("w-goal");
        flushAndClear();
        String sql = "UPDATE users SET monthly_goal = ? WHERE id = ?";

        jdbcTemplate.update(sql, 1, staff.getId());
        jdbcTemplate.update(sql, 9999999, staff.getId());
        assertThat(userRepository.findById(staff.getId()).orElseThrow().getMonthlyGoal()).isEqualTo(9999999);
        jdbcTemplate.update(sql, null, staff.getId());
        entityManager.clear();
        assertThat(userRepository.findById(staff.getId()).orElseThrow().getMonthlyGoal()).isNull();

        assertThatThrownBy(() -> jdbcTemplate.update(sql, 0, staff.getId()))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("Check constraint");
        assertThatThrownBy(() -> jdbcTemplate.update(sql, 10000000, staff.getId()))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("Check constraint");
    }

    @Test
    void 時給の行_保存すると登録日時が入り_読み直すと同じ値になる() {
        User staff = saveUser("w-save");
        StaffWage saved = saveWage(staff, FROM, null, 1100);
        flushAndClear();

        StaffWage actual = staffWageRepository.findById(saved.getId()).orElseThrow();

        assertThat(actual.getUser().getId()).isEqualTo(staff.getId());
        assertThat(actual.getStartDate()).isEqualTo(FROM);
        assertThat(actual.getEndDate()).isNull();
        assertThat(actual.getHourlyWage()).isEqualTo(1100);
        assertThat(actual.getCreatedAt()).isNotNull();
        assertThat(actual.getUpdatedAt()).isNotNull();
    }

    @Test
    void 時給の行_開始日と終了日が同じ日と時給1と99999は入る() {
        User staff = saveUser("w-ok");
        String sql = "INSERT INTO staff_wages (user_id, start_date, end_date, hourly_wage) VALUES (?, ?, ?, ?)";

        jdbcTemplate.update(sql, staff.getId(), FROM, FROM, 1);
        jdbcTemplate.update(sql, staff.getId(), TO, null, 99999);

        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM staff_wages WHERE user_id = ?", Integer.class,
                staff.getId())).isEqualTo(2);
    }

    @Test
    void 時給の行_終了日が開始日より前と時給0と100000は入らない() {
        User staff = saveUser("w-ng");
        flushAndClear();
        String sql = "INSERT INTO staff_wages (user_id, start_date, end_date, hourly_wage) VALUES (?, ?, ?, ?)";

        assertThatThrownBy(() -> jdbcTemplate.update(sql, staff.getId(), FROM, FROM.minusDays(1), 1000))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("Check constraint");
        assertThatThrownBy(() -> jdbcTemplate.update(sql, staff.getId(), FROM, null, 0))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("Check constraint");
        assertThatThrownBy(() -> jdbcTemplate.update(sql, staff.getId(), FROM, null, 100000))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("Check constraint");
    }

    @Test
    void 時給の行_ユーザーを消すと一緒に消える() {
        User staff = saveUser("w-cascade");
        saveWage(staff, FROM, null, 1000);
        flushAndClear();

        jdbcTemplate.update("DELETE FROM users WHERE id = ?", staff.getId());

        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM staff_wages WHERE user_id = ?", Integer.class,
                staff.getId())).isZero();
    }

    // ---------- StaffWageRepository ----------

    @Test
    void findByUserIdOrderByStartDateDesc_適用開始日の新しい順で_ほかの人の行は出ない() {
        User staff = saveUser("w-list");
        User other = saveUser("w-list-other");
        saveWage(staff, LocalDate.of(2026, 4, 1), LocalDate.of(2026, 9, 30), 1000);
        saveWage(staff, LocalDate.of(2026, 10, 1), null, 1100);
        saveWage(other, LocalDate.of(2026, 10, 1), null, 1200);
        flushAndClear();

        List<StaffWage> actual = staffWageRepository.findByUserIdOrderByStartDateDesc(staff.getId());

        assertThat(actual).extracting(StaffWage::getHourlyWage).containsExactly(1100, 1000);
    }

    @Test
    void findByIdAndUserId_自分の行は見つかり_ほかの人のIDでは見つからない() {
        User staff = saveUser("w-one");
        User other = saveUser("w-one-other");
        StaffWage wage = saveWage(staff, FROM, null, 1000);
        flushAndClear();

        assertThat(staffWageRepository.findByIdAndUserId(wage.getId(), staff.getId())).isPresent();
        assertThat(staffWageRepository.findByIdAndUserId(wage.getId(), other.getId())).isEmpty();
    }

    @Test
    void findOverlapping_開始日がtoより後の行は出ず_toと同じ日は出る() {
        User staff = saveUser("w-start");
        saveWage(staff, TO, TO, 1000);
        saveWage(staff, TO.plusDays(1), null, 1100);
        flushAndClear();

        List<StaffWage> actual = staffWageRepository.findOverlapping(staff.getId(), FROM, TO, null);

        assertThat(actual).extracting(StaffWage::getHourlyWage).containsExactly(1000);
    }

    @Test
    void findOverlapping_終了日がnullなら出て_fromと同じ日なら出て_fromより前なら出ない() {
        User staff = saveUser("w-end");
        saveWage(staff, LocalDate.of(2026, 1, 1), FROM.minusDays(1), 900);
        saveWage(staff, FROM.minusDays(10), FROM, 1000);
        saveWage(staff, FROM.plusDays(1), null, 1100);
        flushAndClear();

        List<StaffWage> actual = staffWageRepository.findOverlapping(staff.getId(), FROM, TO, null);

        assertThat(actual).extracting(StaffWage::getHourlyWage).containsExactly(1000, 1100);
    }

    @Test
    void findOverlapping_excludeIdを渡すとその行だけ除き_ほかの人の行は出ない() {
        User staff = saveUser("w-ex");
        User other = saveUser("w-ex-other");
        StaffWage self = saveWage(staff, FROM, FROM.plusDays(5), 1000);
        saveWage(staff, FROM.plusDays(6), null, 1100);
        saveWage(other, FROM, null, 1200);
        flushAndClear();

        List<StaffWage> excluded = staffWageRepository.findOverlapping(staff.getId(), FROM, TO, self.getId());
        List<StaffWage> notExcluded = staffWageRepository.findOverlapping(staff.getId(), FROM, TO, null);

        assertThat(excluded).extracting(StaffWage::getHourlyWage).containsExactly(1100);
        assertThat(notExcluded).extracting(StaffWage::getHourlyWage).containsExactly(1000, 1100);
    }

    @Test
    void findOverlapping_toがnullでない無期限の行と_toがnullの範囲が重なる() {
        User staff = saveUser("w-open");
        saveWage(staff, FROM, null, 1000);
        flushAndClear();

        // SM-03-1 で終了日なしの行を足すときは to に十分先の日を渡す（StaffWageService）。
        List<StaffWage> actual = staffWageRepository.findOverlapping(staff.getId(), TO, LocalDate.of(9999, 12, 31),
                null);

        assertThat(actual).hasSize(1);
    }

    // ---------- ShiftAssignmentRepository#findPublishedAssignedBetween ----------

    @Test
    void findPublishedAssignedBetween_すべての条件を満たす行だけ_日付と開始時刻の順に出る() {
        User staff = saveUser("w-asg");
        User other = saveUser("w-asg-other");
        ShiftPeriod published = savePeriod(LocalDate.of(2026, 11, 16), PeriodStatus.PUBLISHED);
        ShiftPeriod closed = savePeriod(LocalDate.of(2026, 12, 1), PeriodStatus.CLOSED);
        // すべて真（両端の日・同じ日の2件）
        saveAssignment(published, staff, FROM, "17:00", "22:00", SlotIds.EVENING, AssignmentStatus.ASSIGNED);
        saveAssignment(published, staff, FROM, "08:00", "17:00", SlotIds.DAY, AssignmentStatus.ASSIGNED);
        saveAssignment(published, staff, FROM.plusDays(13), "10:00", "15:00", null, AssignmentStatus.ASSIGNED);
        // 人が違う
        saveAssignment(published, other, FROM.plusDays(1), "08:00", "17:00", SlotIds.DAY, AssignmentStatus.ASSIGNED);
        // 欠勤
        saveAssignment(published, staff, FROM.plusDays(2), "08:00", "17:00", SlotIds.DAY, AssignmentStatus.ABSENT);
        // 公開前の期間
        saveAssignment(closed, staff, LocalDate.of(2026, 12, 2), "08:00", "17:00", SlotIds.DAY,
                AssignmentStatus.ASSIGNED);
        // 範囲の前の日・後の日
        saveAssignment(published, staff, FROM.minusDays(1), "08:00", "17:00", SlotIds.DAY, AssignmentStatus.ASSIGNED);
        flushAndClear();

        List<ShiftAssignment> actual = assignmentRepository.findPublishedAssignedBetween(staff.getId(), FROM,
                FROM.plusDays(13));

        assertThat(actual).extracting(ShiftAssignment::getWorkDate, ShiftAssignment::getStartTime).containsExactly(
                tuple(FROM, LocalTime.of(8, 0)), tuple(FROM, LocalTime.of(17, 0)),
                tuple(FROM.plusDays(13), LocalTime.of(10, 0)));
        // 枠は一緒に取ってある（時間指定は枠なし＝null）
        assertThat(actual.get(0).getSlot().getName()).isEqualTo("日勤");
        assertThat(actual.get(2).getSlot()).isNull();
    }

    @Test
    void findPublishedAssignedBetween_範囲の後の日は出ない() {
        User staff = saveUser("w-asg-to");
        ShiftPeriod published = savePeriod(LocalDate.of(2026, 11, 16), PeriodStatus.PUBLISHED);
        saveAssignment(published, staff, FROM.plusDays(5), "08:00", "17:00", SlotIds.DAY, AssignmentStatus.ASSIGNED);
        flushAndClear();

        List<ShiftAssignment> actual = assignmentRepository.findPublishedAssignedBetween(staff.getId(), FROM,
                FROM.plusDays(4));

        assertThat(actual).isEmpty();
    }

    // ---------- テストデータを作る道具 ----------

    private User saveUser(String loginId) {
        User user = new User();
        user.setLoginId(loginId);
        user.setPasswordHash("dummy-hash");
        user.setName(loginId + "さん");
        user.setNameKana("あ");
        user.setRole(Role.STAFF);
        user.setActive(true);
        user.setMustChangePassword(false);
        return userRepository.save(user);
    }

    private StaffWage saveWage(User user, LocalDate start, LocalDate end, int hourlyWage) {
        StaffWage wage = new StaffWage();
        wage.setUser(user);
        wage.setStartDate(start);
        wage.setEndDate(end);
        wage.setHourlyWage(hourlyWage);
        return staffWageRepository.save(wage);
    }

    private ShiftPeriod savePeriod(LocalDate startDate, PeriodStatus status) {
        ShiftPeriod period = new ShiftPeriod();
        period.setStartDate(startDate);
        period.setEndDate(startDate.plusDays(13));
        period.setDeadlineAt(LocalDateTime.of(startDate.minusDays(10), LocalTime.of(23, 59)));
        period.setStatus(status);
        entityManager.persist(period);
        return period;
    }

    private void saveAssignment(ShiftPeriod period, User user, LocalDate workDate, String start, String end,
            Byte slotId, AssignmentStatus status) {
        ShiftAssignment assignment = new ShiftAssignment();
        assignment.setPeriod(period);
        assignment.setUser(user);
        assignment.setWorkDate(workDate);
        assignment.setSlot(slotId == null ? null : entityManager.getReference(Slot.class, slotId));
        assignment.setStartTime(LocalTime.parse(start));
        assignment.setEndTime(LocalTime.parse(end));
        assignment.setStatus(status);
        assignmentRepository.save(assignment);
    }

    /** 書き込みをDBへ出し、キャッシュを捨てて、次の検索で本当にSQLが流れるようにする。 */
    private void flushAndClear() {
        entityManager.flush();
        entityManager.clear();
    }
}
