package jp.numajo.fgroup.shift.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import jp.numajo.fgroup.shift.constant.SlotIds;
import jp.numajo.fgroup.shift.entity.ShiftAssignment;
import jp.numajo.fgroup.shift.entity.Slot;
import jp.numajo.fgroup.shift.entity.StaffWage;
import jp.numajo.fgroup.shift.repository.ShiftAssignmentRepository;
import jp.numajo.fgroup.shift.repository.ShiftPeriodRepository;
import jp.numajo.fgroup.shift.repository.StaffWageRepository;
import jp.numajo.fgroup.shift.repository.UserRepository;
import jp.numajo.fgroup.shift.service.WageService.DayMinutes;

/**
 * WageService の static メソッドと計算の部品の単体テスト（20-SB-07 3.3〜3.5、7章 No.1〜4・15、97 2.1）。
 *
 * <pre>
 * breakMinutes（判定条件網羅・条件網羅）
 *  判定1 slotId == null                     | 真：時間指定、偽：枠
 *  判定2 （時間指定）重なり &gt; 360            | 真：60（361分・420分）、偽：0（360分・240分・0分）
 *  判定3 （枠）slotId == DAY                 | 真：60、偽：0（夕勤）
 *
 * nightMinutes（命令網羅・判定条件網羅。重なりの max(0, …) が 0 になる／ならないの両方）
 *  21:00〜23:00 → 60（夜だけ重なる）、4:00〜6:00 → 60（朝だけ重なる）、8:00〜22:00 → 0（どちらも重ならない）
 *  0:00〜23:30 → 300＋90（両方重なる）
 *
 * DayMinutes.of（深夜の実働：休憩を深夜でない時間から先に引く）
 *  休憩 − (時間 − 深夜) &lt;= 0 → 深夜はそのまま（日勤 8:00〜17:00）
 *  休憩 − (時間 − 深夜) &gt; 0  → 深夜から引かれる（日勤の枠で 22:00〜23:30 → 深夜90、休憩60、深夜の実働30）
 *  1日の実働 &gt; 480 → 残業、&lt;= 480 → 残業0（ちょうど480も0）
 *
 * isFinished（複数条件網羅：A 勤務日 &lt; 今日 || (B 勤務日 = 今日 &amp;&amp; C 終了 &lt;= 今)）
 *  A真 → 終わり／A偽B真C真（前・ちょうど）→ 終わり／A偽B真C偽 → 終わっていない／A偽B偽 → 終わっていない
 *
 * wageOn（複数条件網羅：A 開始 &lt;= 勤務日 &amp;&amp; (B 終了が null || C 勤務日 &lt;= 終了)）
 *  A偽 → 使わない／A真B真 → 使う／A真B偽C真（終了日ちょうど）→ 使う／A真B偽C偽 → 使わない
 *
 * percent：base が 0 → 0／見込が base 未満 → 切り捨て／base より大きい → 100
 * isViewable：12か月前・1か月後は真、13か月前・2か月後は偽
 * defaultPayMonth：12/15 → 2026-12、12/16 → 2027-01
 * </pre>
 */
class WageServiceStaticTests {

    private static final ZoneId TOKYO = ZoneId.of("Asia/Tokyo");

    // ---------------------------------------------------------------- breakMinutes（7章 No.2）

    @ParameterizedTest(name = "枠 {0} の休憩は {1} 分")
    @CsvSource({ "1, 60", "2, 0" })
    void breakMinutes_日勤は60分で夕勤は0分(byte slotId, int expected) {
        assertThat(WageService.breakMinutes(slotId, LocalTime.of(8, 0), LocalTime.of(17, 0))).isEqualTo(expected);
    }

    @ParameterizedTest(name = "時間指定 {0}〜{1}（日勤帯と {2} 分）の休憩は {3} 分")
    @CsvSource({
            "08:00, 14:01, 361, 60",
            "08:00, 15:00, 420, 60",
            "08:00, 14:00, 360, 0",
            "13:00, 22:00, 240, 0",
            "17:00, 21:30, 0, 0" })
    void breakMinutes_時間指定は日勤帯と360分を超えて重なると60分(LocalTime start, LocalTime end, int overlap,
            int expected) {
        assertThat(WageService.breakMinutes(null, start, end)).isEqualTo(expected);
    }

    // ---------------------------------------------------------------- nightMinutes（7章 No.3）

    @ParameterizedTest(name = "{0}〜{1} の深夜は {2} 分")
    @CsvSource({
            "21:00, 23:00, 60",
            "04:00, 06:00, 60",
            "08:00, 22:00, 0",
            "00:00, 23:30, 390" })
    void nightMinutes_22時から翌5時と重なる分(LocalTime start, LocalTime end, int expected) {
        assertThat(WageService.nightMinutes(start, end)).isEqualTo(expected);
    }

    // ---------------------------------------------------------------- dayNumerator・計算の例（7章 No.1）

    @Test
    void dayNumerator_時給と実働と割増を6000倍で返す() {
        // 1,000 ×（780×100 ＋ 300×25 ＋ 0×25）＝ 85,500,000
        assertThat(WageService.dayNumerator(1000, 780, 300, 0, 25, 25)).isEqualTo(85_500_000L);
        // 深夜の割増も足す：1,000 ×（60×100 ＋ 0 ＋ 60×50）＝ 9,000,000
        assertThat(WageService.dayNumerator(1000, 60, 0, 60, 25, 50)).isEqualTo(9_000_000L);
    }

    @Test
    void dayNumerator_大きな値でもintで桁あふれしない() {
        // 99,999 × 900分 × 100 は int の上限を超える
        assertThat(WageService.dayNumerator(99999, 900, 420, 0, 100, 100)).isEqualTo(99999L * (90000 + 42000));
    }

    @ParameterizedTest(name = "計算の例 No.{0}：金額 {1} 円")
    @CsvSource({
            "1, 8000",
            "2, 5000",
            "3, 14250",
            "4, 9250",
            "5, 6000",
            "6, 6000",
            "7, 4747" })
    void 計算の例_20_SB_07の3_3の表どおり(int no, long expected) {
        List<ShiftAssignment> day = switch (no) {
            case 1 -> List.of(assignment(SlotIds.DAY, "08:00", "17:00"));
            case 2 -> List.of(assignment(SlotIds.EVENING, "17:00", "22:00"));
            case 3 -> List.of(assignment(SlotIds.DAY, "08:00", "17:00"), assignment(SlotIds.EVENING, "17:00", "22:00"));
            case 4 -> List.of(assignment(null, "13:00", "22:00"));
            case 5 -> List.of(assignment(null, "08:00", "15:00"));
            case 6 -> List.of(assignment(null, "08:00", "14:00"));
            default -> List.of(assignment(null, "17:00", "21:30"));
        };
        int wage = no == 7 ? 1055 : 1000;

        long numerator = DayMinutes.of(day).numerator(wage, 25, 25);

        assertThat(Math.floorDiv(numerator, WageService.DIVISOR)).isEqualTo(expected);
    }

    // ---------------------------------------------------------------- DayMinutes（7章 No.4・残業）

    @Test
    void DayMinutes_休憩が深夜でない時間で足りるとき_深夜はそのまま() {
        DayMinutes m = DayMinutes.of(List.of(assignment(null, "17:00", "23:00")));

        // 時間指定 17:00〜23:00：日勤帯と0分なので休憩0、深夜60
        assertThat(m).isEqualTo(new DayMinutes(360, 0, 60));
    }

    @Test
    void DayMinutes_休憩が深夜でない時間より長いとき_深夜から引かれる() {
        DayMinutes m = DayMinutes.of(List.of(assignment(SlotIds.DAY, "22:00", "23:30")));

        // 時間90・深夜90・休憩60：深夜でない時間は0分なので、休憩60は深夜から引く
        assertThat(m).isEqualTo(new DayMinutes(30, 0, 30));
    }

    @Test
    void DayMinutes_休憩の一部が深夜から引かれる() {
        DayMinutes m = DayMinutes.of(List.of(assignment(SlotIds.DAY, "21:30", "23:30")));

        // 時間120・深夜90・深夜でない30・休憩60：30は深夜でない時間から、残り30は深夜から
        assertThat(m).isEqualTo(new DayMinutes(60, 0, 60));
    }

    @ParameterizedTest(name = "実働 {0}〜{1} は残業 {2} 分")
    @CsvSource({ "08:00, 16:00, 0", "08:00, 16:01, 1" })
    void DayMinutes_実働480分ちょうどは残業0で481分から残業(String start, String end, int overtime) {
        // 時間指定で日勤帯と480分・481分 → 休憩60。実働は 420・421
        DayMinutes withBreak = DayMinutes.of(List.of(assignment(null, start, end)));
        // 夕勤の枠として扱えば休憩0なので実働は 480・481
        DayMinutes noBreak = DayMinutes.of(List.of(assignment(SlotIds.EVENING, start, end)));

        assertThat(withBreak.overtime()).isZero();
        assertThat(noBreak.overtime()).isEqualTo(overtime);
    }

    @Test
    void DayMinutes_割当がなければ全部0() {
        assertThat(DayMinutes.of(List.of())).isEqualTo(new DayMinutes(0, 0, 0));
    }

    // ---------------------------------------------------------------- isFinished（7章 No.9）

    @ParameterizedTest(name = "勤務日 {0} 終了 {1}（今日 12/8 13:00）は終わり＝{2}")
    @CsvSource({
            "2026-12-07, 22:00, true",
            "2026-12-08, 12:59, true",
            "2026-12-08, 13:00, true",
            "2026-12-08, 13:01, false",
            "2026-12-09, 08:00, false" })
    void isFinished_今日より前か今日で終了時刻が今以前なら終わり(LocalDate workDate, LocalTime end, boolean expected) {
        ShiftAssignment a = assignment(SlotIds.DAY, "08:00", end.toString());
        a.setWorkDate(workDate);

        assertThat(WageService.isFinished(a, LocalDate.of(2026, 12, 8), LocalTime.of(13, 0))).isEqualTo(expected);
    }

    // ---------------------------------------------------------------- wageOn（7章 No.7・8）

    @Test
    void wageOn_開始日と終了日の両端を含み_範囲外とないときはnull() {
        StaffWage old = wage("2026-04-01", "2026-11-30", 1000);
        StaffWage now = wage("2026-12-01", null, 1100);
        List<StaffWage> wages = List.of(old, now);

        assertThat(WageService.wageOn(wages, LocalDate.of(2026, 3, 31))).isNull();
        assertThat(WageService.wageOn(wages, LocalDate.of(2026, 4, 1))).isEqualTo(1000);
        assertThat(WageService.wageOn(wages, LocalDate.of(2026, 11, 30))).isEqualTo(1000);
        assertThat(WageService.wageOn(wages, LocalDate.of(2026, 12, 1))).isEqualTo(1100);
        assertThat(WageService.wageOn(wages, LocalDate.of(2099, 1, 1))).isEqualTo(1100);
        assertThat(WageService.wageOn(List.of(old), LocalDate.of(2026, 12, 1))).isNull();
        assertThat(WageService.wageOn(List.of(), LocalDate.of(2026, 12, 1))).isNull();
    }

    // ---------------------------------------------------------------- percent（7章 No.11・12）

    @ParameterizedTest(name = "{0} ÷ {1} は {2}%")
    @CsvSource({ "0, 0, 0", "23000, 47000, 48", "47000, 50000, 94", "60000, 50000, 100", "50000, 50000, 100" })
    void percent_base0なら0_それ以外は100を上限に切り捨て(long amount, long base, int expected) {
        assertThat(WageService.percent(amount, base)).isEqualTo(expected);
    }

    // ---------------------------------------------------------------- 表示の文字（3.5）

    @Test
    void 表示の文字_金額と時間とセルの形() {
        assertThat(WageService.yen(47000)).isEqualTo("47,000円");
        assertThat(WageService.yen(0)).isEqualTo("0円");
        assertThat(WageService.minutes(2730)).isEqualTo("45時間30分");
        assertThat(WageService.minutes(480)).isEqualTo("8時間00分");
        assertThat(WageService.cellMinutes(0)).isEqualTo("－");
        assertThat(WageService.cellMinutes(65)).isEqualTo("1時間05分");
    }

    // ---------------------------------------------------------------- isViewable・defaultPayMonth（7章 No.14〜16）

    @ParameterizedTest(name = "既定 2026-12 のとき {0} は見られる＝{1}")
    @CsvSource({ "2025-11, false", "2025-12, true", "2026-12, true", "2027-01, true", "2027-02, false" })
    void isViewable_12か月前から1か月後まで(String payMonth, boolean expected) {
        assertThat(WageService.isViewable(YearMonth.parse(payMonth), YearMonth.of(2026, 12))).isEqualTo(expected);
    }

    @ParameterizedTest(name = "今日 {0} の既定の支払月は {1}")
    @CsvSource({ "2026-12-01, 2026-12", "2026-12-15, 2026-12", "2026-12-16, 2027-01", "2026-12-31, 2027-01" })
    void defaultPayMonth_15日以前は今月で16日以降は来月(LocalDate today, String expected) {
        Clock clock = Clock.fixed(LocalDateTime.of(today, LocalTime.NOON).atZone(TOKYO).toInstant(), TOKYO);
        WageService service = new WageService(mock(ShiftAssignmentRepository.class),
                mock(ShiftPeriodRepository.class), mock(StaffWageRepository.class), mock(UserRepository.class),
                mock(StoreSettingService.class), clock);

        assertThat(service.defaultPayMonth()).isEqualTo(YearMonth.parse(expected));
    }

    // ---------------------------------------------------------------- 部品

    private static ShiftAssignment assignment(Byte slotId, String start, String end) {
        ShiftAssignment a = new ShiftAssignment();
        if (slotId != null) {
            Slot slot = new Slot();
            slot.setId(slotId);
            slot.setName(slotId == SlotIds.DAY ? "日勤" : "夕勤");
            a.setSlot(slot);
        }
        a.setWorkDate(LocalDate.of(2026, 12, 1));
        a.setStartTime(LocalTime.parse(start));
        a.setEndTime(LocalTime.parse(end));
        return a;
    }

    private static StaffWage wage(String start, String end, int hourlyWage) {
        StaffWage w = new StaffWage();
        w.setStartDate(LocalDate.parse(start));
        w.setEndDate(end == null ? null : LocalDate.parse(end));
        w.setHourlyWage(hourlyWage);
        return w;
    }
}
