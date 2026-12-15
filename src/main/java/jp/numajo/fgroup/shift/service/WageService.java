package jp.numajo.fgroup.shift.service;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import jp.numajo.fgroup.shift.constant.PeriodStatus;
import jp.numajo.fgroup.shift.constant.SlotIds;
import jp.numajo.fgroup.shift.dto.WageDayRow;
import jp.numajo.fgroup.shift.dto.WagePageView;
import jp.numajo.fgroup.shift.entity.ShiftAssignment;
import jp.numajo.fgroup.shift.entity.ShiftPeriod;
import jp.numajo.fgroup.shift.entity.StaffWage;
import jp.numajo.fgroup.shift.entity.StoreSetting;
import jp.numajo.fgroup.shift.entity.User;
import jp.numajo.fgroup.shift.exception.ResourceNotFoundException;
import jp.numajo.fgroup.shift.repository.ShiftAssignmentRepository;
import jp.numajo.fgroup.shift.repository.ShiftPeriodRepository;
import jp.numajo.fgroup.shift.repository.StaffWageRepository;
import jp.numajo.fgroup.shift.repository.UserRepository;
import jp.numajo.fgroup.shift.util.DateTimeUtil;
import lombok.RequiredArgsConstructor;

/**
 * SB-07 給料の見込みの計算（20-SB-07 3章、10_基本設計書 6.6、30-05 2.6）。
 *
 * <p>
 * 打刻はないため、公開済みの期間の出勤（ASSIGNED）の割当から見込みを出す。
 * 金額は long の整数で計算し（double は使わない）、6000 で割るのは期間の合計と表示用の1日の金額だけにする。
 * 6000 ＝ 60（分→時間）× 100（割増率の%）。
 * </p>
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class WageService {

    /** 締め日（この日まではその月の支払い。16日からは翌月の支払い） */
    static final int CLOSING_DAY = 15;

    /** 支払日 */
    static final int PAY_DAY = 25;

    /** 見られる範囲：既定の支払月より何か月前まで（過去12回分） */
    public static final int VIEWABLE_PAST_MONTHS = 12;

    /** 見られる範囲：既定の支払月より何か月後まで（次の1回分） */
    public static final int VIEWABLE_FUTURE_MONTHS = 1;

    /** 1日の実働のうち、これを超えた分が残業（分） */
    static final int OVERTIME_THRESHOLD_MINUTES = 480;

    /** 日勤・時間指定の休憩（分） */
    static final int BREAK_MINUTES = 60;

    /** 時間指定で、日勤の時間帯と重なる分がこれを「超える」と休憩がある（分） */
    static final int TIME_BREAK_THRESHOLD_MINUTES = 360;

    /** 日勤の時間帯（8:00〜17:00）を0:00からの分で表したもの */
    static final int DAY_BAND_START = 8 * 60;
    static final int DAY_BAND_END = 17 * 60;

    /** 深夜の時間帯（0:00〜5:00 と 22:00〜24:00）を0:00からの分で表したもの */
    static final int NIGHT_MORNING_END = 5 * 60;
    static final int NIGHT_EVENING_START = 22 * 60;
    static final int END_OF_DAY = 24 * 60;

    /** 1日の金額を6000倍で持つ（60分 × 100%）ので、最後にこの値で割る */
    static final long DIVISOR = 6000L;

    /** 割増なしの率（%） */
    static final int BASE_PERCENT = 100;

    /** 時給がない日の時給の表示 */
    static final String UNSET_LABEL = "未設定";

    /** 0分のときの表の表示 */
    static final String ZERO_LABEL = "－";

    private final ShiftAssignmentRepository shiftAssignmentRepository;
    private final ShiftPeriodRepository shiftPeriodRepository;
    private final StaffWageRepository staffWageRepository;
    private final UserRepository userRepository;
    private final StoreSettingService storeSettingService;
    private final Clock clock;

    /**
     * 既定の支払月（20-SB-07 3.1-1-1）。今日が15日以前なら今月、16日以降なら来月。
     *
     * @return 既定の支払月
     */
    public YearMonth defaultPayMonth() {
        LocalDate today = LocalDate.now(clock);
        YearMonth thisMonth = YearMonth.from(today);
        return today.getDayOfMonth() <= CLOSING_DAY ? thisMonth : thisMonth.plusMonths(1);
    }

    /**
     * SB-07 の画面に出す値を作る（20-SB-07 3.1-2、3.3〜3.5）。
     *
     * @param userId   バイトのユーザーID
     * @param payMonth 支払月（見られる範囲に入っていること。Controller で決める）
     * @return 画面に出す値
     * @throws ResourceNotFoundException ユーザーがいない
     */
    public WagePageView getPage(Long userId, YearMonth payMonth) {
        LocalDate today = LocalDate.now(clock);
        LocalTime now = LocalTime.now(clock);
        LocalDate from = payMonth.minusMonths(1).atDay(CLOSING_DAY + 1);
        LocalDate to = payMonth.atDay(CLOSING_DAY);
        LocalDate payDate = payMonth.atDay(PAY_DAY);

        StoreSetting setting = storeSettingService.get();
        int overtimePercent = setting.getOvertimePremiumPercent();
        int nightPercent = setting.getNightPremiumPercent();
        List<StaffWage> wages = staffWageRepository.findOverlapping(userId, from, to, null);
        Integer monthlyGoal = findUser(userId).getMonthlyGoal();

        // 勤務日ごとにまとめる（割当は勤務日→開始時刻の順で来るので、その順のまま）
        Map<LocalDate, List<ShiftAssignment>> byDay = shiftAssignmentRepository
                .findPublishedAssignedBetween(userId, from, to).stream()
                .collect(Collectors.groupingBy(ShiftAssignment::getWorkDate, LinkedHashMap::new, Collectors.toList()));

        List<WageDayRow> days = new ArrayList<>();
        long expectedNumerator = 0;
        long earnedNumerator = 0;
        int totalWork = 0;
        int totalOvertime = 0;
        int totalNight = 0;
        int unsetWageDays = 0;
        for (Map.Entry<LocalDate, List<ShiftAssignment>> entry : byDay.entrySet()) {
            LocalDate workDate = entry.getKey();
            List<ShiftAssignment> all = entry.getValue();
            List<ShiftAssignment> done = all.stream().filter(a -> isFinished(a, today, now)).toList();
            DayMinutes allMinutes = DayMinutes.of(all);
            DayMinutes doneMinutes = DayMinutes.of(done);
            Integer hourlyWage = wageOn(wages, workDate);

            long dayNumerator = 0;
            if (hourlyWage == null) {
                unsetWageDays++;
            } else {
                dayNumerator = allMinutes.numerator(hourlyWage, overtimePercent, nightPercent);
                earnedNumerator += doneMinutes.numerator(hourlyWage, overtimePercent, nightPercent);
            }
            expectedNumerator += dayNumerator;
            totalWork += allMinutes.work();
            totalOvertime += allMinutes.overtime();
            totalNight += allMinutes.nightWork();

            long amount = Math.floorDiv(dayNumerator, DIVISOR);
            days.add(new WageDayRow(workDate, DateTimeUtil.shortDateWithDay(workDate), shiftLabel(all),
                    allMinutes.work(), cellMinutes(allMinutes.work()), allMinutes.overtime(),
                    cellMinutes(allMinutes.overtime()), allMinutes.nightWork(), cellMinutes(allMinutes.nightWork()),
                    hourlyWage, hourlyWage == null ? UNSET_LABEL : yen(hourlyWage), amount, yen(amount),
                    done.size() == all.size()));
        }

        long expected = Math.floorDiv(expectedNumerator, DIVISOR);
        long earned = Math.floorDiv(earnedNumerator, DIVISOR);
        // 円グラフの外周：目標があれば目標、なければ給料見込（20-SB-07 3.4）
        long base = monthlyGoal != null ? monthlyGoal : expected;
        int earnedPercent = percent(earned, base);
        int expectedPercent = percent(expected, base);

        YearMonth defaultPayMonth = defaultPayMonth();
        YearMonth prev = payMonth.minusMonths(1);
        YearMonth next = payMonth.plusMonths(1);
        return new WagePageView(payMonth, payDate, DateTimeUtil.fullDate(payDate) + "払い", from, to,
                "（" + DateTimeUtil.period(from, to) + "）",
                isViewable(prev, defaultPayMonth) ? prev : null,
                isViewable(next, defaultPayMonth) ? next : null,
                monthlyGoal, monthlyGoal == null ? UNSET_LABEL : yen(monthlyGoal),
                earned, yen(earned), expected, yen(expected), earnedPercent, expectedPercent,
                "今日までの給料 " + yen(earned) + "、給料見込 " + yen(expected),
                totalWork, minutes(totalWork), totalOvertime, minutes(totalOvertime), totalNight, minutes(totalNight),
                days, unsetWageDays, hasUnpublished(from, to));
    }

    /**
     * 月間目標を保存する（20-SB-07 3.2-2）。自分の設定なので操作ログは残さない（94 4.2）。
     *
     * @param userId      バイトのユーザーID
     * @param monthlyGoal 月間目標（円。null なら目標を消す）
     * @throws ResourceNotFoundException ユーザーがいない
     */
    @Transactional
    public void saveGoal(Long userId, Integer monthlyGoal) {
        findUser(userId).setMonthlyGoal(monthlyGoal);
    }

    /**
     * 支払月が見られる範囲（既定の支払月の12か月前〜1か月後）に入っているか（20-SB-07 3.1-1-3）。
     *
     * @param payMonth        調べる支払月
     * @param defaultPayMonth 既定の支払月
     * @return 範囲に入っていれば true
     */
    public static boolean isViewable(YearMonth payMonth, YearMonth defaultPayMonth) {
        return !payMonth.isBefore(defaultPayMonth.minusMonths(VIEWABLE_PAST_MONTHS))
                && !payMonth.isAfter(defaultPayMonth.plusMonths(VIEWABLE_FUTURE_MONTHS));
    }

    /**
     * 休憩の分（20-SB-07 3.3-1-2）。日勤は60分、夕勤は0分。
     * 時間指定（slotId が null）は、日勤の時間帯 8:00〜17:00 と重なる分が360分を超えるなら60分、それ以外は0分。
     *
     * @param slotId 枠のID（時間指定は null）
     * @param start  開始時刻
     * @param end    終了時刻
     * @return 休憩（分）
     */
    public static int breakMinutes(Byte slotId, LocalTime start, LocalTime end) {
        if (slotId == null) {
            int overlap = overlap(toMinutes(start), toMinutes(end), DAY_BAND_START, DAY_BAND_END);
            return overlap > TIME_BREAK_THRESHOLD_MINUTES ? BREAK_MINUTES : 0;
        }
        return slotId == SlotIds.DAY ? BREAK_MINUTES : 0;
    }

    /**
     * 深夜（22:00〜翌5:00）と重なる分（20-SB-07 3.3-1-4）。割当は日をまたがない。
     *
     * @param start 開始時刻
     * @param end   終了時刻
     * @return 深夜の分
     */
    public static int nightMinutes(LocalTime start, LocalTime end) {
        int s = toMinutes(start);
        int e = toMinutes(end);
        return overlap(s, e, 0, NIGHT_MORNING_END) + overlap(s, e, NIGHT_EVENING_START, END_OF_DAY);
    }

    /**
     * 1日の金額の6000倍（20-SB-07 3.3-4）。
     * 時給 ×（実働 × 100 ＋ 残業 × 残業の割増率 ＋ 深夜の実働 × 深夜の割増率）。
     *
     * @param hourlyWage       時給（円）
     * @param workMinutes      実働（分）
     * @param overtimeMinutes  残業（分）
     * @param nightWorkMinutes 深夜の実働（分）
     * @param overtimePercent  残業の割増率（%）
     * @param nightPercent     深夜の割増率（%）
     * @return 1日の金額の6000倍
     */
    public static long dayNumerator(int hourlyWage, int workMinutes, int overtimeMinutes, int nightWorkMinutes,
            int overtimePercent, int nightPercent) {
        return (long) hourlyWage * ((long) workMinutes * BASE_PERCENT + (long) overtimeMinutes * overtimePercent
                + (long) nightWorkMinutes * nightPercent);
    }

    // ---------------------------------------------------------------- 部品

    private User findUser(Long userId) {
        return userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("user id=" + userId));
    }

    /** 割当が終わったか（20-SB-07 3.3-5）。勤務日が今日より前、または今日で終了時刻が今の時刻以前。 */
    static boolean isFinished(ShiftAssignment assignment, LocalDate today, LocalTime now) {
        return assignment.getWorkDate().isBefore(today)
                || assignment.getWorkDate().equals(today) && !assignment.getEndTime().isAfter(now);
    }

    /** その日を含む時給（20-SB-07 3.3-3）。行どうしは重ならない（SM-03-1 で防ぐ）ので最初の1つ。ないときは null。 */
    static Integer wageOn(List<StaffWage> wages, LocalDate workDate) {
        for (StaffWage wage : wages) {
            if (!wage.getStartDate().isAfter(workDate)
                    && (wage.getEndDate() == null || !workDate.isAfter(wage.getEndDate()))) {
                return wage.getHourlyWage();
            }
        }
        return null;
    }

    /** 締め期間に公開されていない募集期間があるか（20-SB-07 3.1-2-6）。2つそろっていない、または PUBLISHED でない期間がある。 */
    private boolean hasUnpublished(LocalDate from, LocalDate to) {
        List<ShiftPeriod> periods = shiftPeriodRepository.findOverlapping(from, to);
        return periods.size() < 2 || periods.stream().anyMatch(p -> p.getStatus() != PeriodStatus.PUBLISHED);
    }

    /** 円グラフの割合（20-SB-07 3.4）。base が 0 なら 0、それ以外は 100 を上限に切り捨て。 */
    static int percent(long amount, long base) {
        if (base == 0) {
            return 0;
        }
        return (int) Math.min(100, amount * 100 / base);
    }

    /** シフトの表示。1日に2つあれば「・」でつなぐ（20-SB-07 2章 No.7-2）。 */
    private static String shiftLabel(List<ShiftAssignment> assignments) {
        return assignments.stream().map(DashboardService::slotLabel).collect(Collectors.joining("・"));
    }

    /** 金額の表示。例：47,000円 */
    static String yen(long amount) {
        return String.format("%,d円", amount);
    }

    /** 時間の表示。例：45時間30分、8時間00分 */
    static String minutes(int minutes) {
        return String.format("%d時間%02d分", minutes / 60, minutes % 60);
    }

    /** 表のセルの時間の表示。0分なら「－」 */
    static String cellMinutes(int minutes) {
        return minutes == 0 ? ZERO_LABEL : minutes(minutes);
    }

    private static int toMinutes(LocalTime time) {
        return time.getHour() * 60 + time.getMinute();
    }

    /** [s, e) と [from, to) の重なり（分）。 */
    private static int overlap(int s, int e, int from, int to) {
        return Math.max(0, Math.min(e, to) - Math.max(s, from));
    }

    /**
     * 1日分（または終わった割当だけ）の実働・残業・深夜の実働（20-SB-07 3.3-1・3.3-2）。
     *
     * @param work      実働（分）
     * @param overtime  残業（分）
     * @param nightWork 深夜の実働（分）
     */
    record DayMinutes(int work, int overtime, int nightWork) {

        /** 割当のリストから1日分を計算する。空なら全部0。 */
        static DayMinutes of(List<ShiftAssignment> assignments) {
            int work = 0;
            int nightWork = 0;
            for (ShiftAssignment a : assignments) {
                int span = toMinutes(a.getEndTime()) - toMinutes(a.getStartTime());
                Byte slotId = a.getSlot() == null ? null : a.getSlot().getId();
                int breakMinutes = breakMinutes(slotId, a.getStartTime(), a.getEndTime());
                int night = nightMinutes(a.getStartTime(), a.getEndTime());
                work += span - breakMinutes;
                // 休憩は深夜でない時間から先に引く（20-SB-07 3.3-1-5）
                nightWork += night - Math.max(0, breakMinutes - (span - night));
            }
            return new DayMinutes(work, Math.max(0, work - OVERTIME_THRESHOLD_MINUTES), nightWork);
        }

        /** 1日の金額の6000倍。 */
        long numerator(int hourlyWage, int overtimePercent, int nightPercent) {
            return dayNumerator(hourlyWage, work, overtime, nightWork, overtimePercent, nightPercent);
        }
    }
}
