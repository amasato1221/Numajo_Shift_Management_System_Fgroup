package jp.numajo.fgroup.shift.service;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import jp.numajo.fgroup.shift.constant.OperationAction;
import jp.numajo.fgroup.shift.constant.Role;
import jp.numajo.fgroup.shift.dto.StaffWagePageView;
import jp.numajo.fgroup.shift.dto.StaffWageRow;
import jp.numajo.fgroup.shift.entity.StaffWage;
import jp.numajo.fgroup.shift.entity.User;
import jp.numajo.fgroup.shift.exception.BusinessException;
import jp.numajo.fgroup.shift.exception.ResourceNotFoundException;
import jp.numajo.fgroup.shift.repository.StaffWageRepository;
import jp.numajo.fgroup.shift.repository.UserRepository;
import jp.numajo.fgroup.shift.util.DateTimeUtil;
import lombok.RequiredArgsConstructor;

/**
 * バイトごとの時給に関する業務（SM-03-1。30-05 3.10、20-SM-03-1 3章）。
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class StaffWageService {

    /** 終わりのない行の重なりを調べるときの、終わりの日（MySQL の DATE の最大値）。 */
    public static final LocalDate OPEN_END = LocalDate.of(9999, 12, 31);

    /** 適用終了日がないときの表示 */
    private static final String NO_END_LABEL = "（なし）";

    private final UserRepository userRepository;
    private final StaffWageRepository staffWageRepository;
    private final OperationLogService operationLogService;

    /** 画面に出す値（20-SM-03-1 3.1-1）。 */
    public StaffWagePageView getPage(Long staffId) {
        User staff = findStaff(staffId);
        List<StaffWageRow> rows = staffWageRepository.findByUserIdOrderByStartDateDesc(staffId).stream()
                .map(StaffWageService::toRow)
                .toList();
        return new StaffWagePageView(staffId, staff.getName(), rows);
    }

    /** 編集する1行（20-SM-03-1 3.1-2）。ほかの人の行・ない行は 404。 */
    public StaffWageRow getRow(Long staffId, Long wageId) {
        return toRow(findWage(staffId, wageId));
    }

    /** 時給を追加する（20-SM-03-1 3.2-2）。 */
    @Transactional
    public void create(Long staffId, LocalDate startDate, LocalDate endDate, int hourlyWage, Long operatorId) {
        User staff = findStaff(staffId);
        checkPeriod(staffId, startDate, endDate, null);

        StaffWage wage = new StaffWage();
        wage.setUser(staff);
        wage.setStartDate(startDate);
        wage.setEndDate(endDate);
        wage.setHourlyWage(hourlyWage);
        staffWageRepository.save(wage);
        operationLogService.record(operatorId, OperationAction.STAFF_WAGE_UPDATE, target(staffId),
                "add " + describe(startDate, endDate, hourlyWage));
    }

    /** 時給を変更する（20-SM-03-1 3.3-2）。値が今と同じなら何もしない。 */
    @Transactional
    public void update(Long staffId, Long wageId, LocalDate startDate, LocalDate endDate, int hourlyWage,
            Long operatorId) {
        findStaff(staffId);
        StaffWage wage = findWage(staffId, wageId);
        checkPeriod(staffId, startDate, endDate, wageId);

        if (wage.getStartDate().equals(startDate) && Objects.equals(wage.getEndDate(), endDate)
                && wage.getHourlyWage() == hourlyWage) {
            return;
        }
        String before = describe(wage.getStartDate(), wage.getEndDate(), wage.getHourlyWage());
        wage.setStartDate(startDate);
        wage.setEndDate(endDate);
        wage.setHourlyWage(hourlyWage);
        operationLogService.record(operatorId, OperationAction.STAFF_WAGE_UPDATE, target(staffId),
                "update " + before + " → " + describe(startDate, endDate, hourlyWage));
    }

    /** 時給を削除する（20-SM-03-1 3.4-1）。 */
    @Transactional
    public void delete(Long staffId, Long wageId, Long operatorId) {
        findStaff(staffId);
        StaffWage wage = findWage(staffId, wageId);
        String detail = "delete " + describe(wage.getStartDate(), wage.getEndDate(), wage.getHourlyWage());
        staffWageRepository.delete(wage);
        operationLogService.record(operatorId, OperationAction.STAFF_WAGE_UPDATE, target(staffId), detail);
    }

    /**
     * 期間のチェック（20-SM-03-1 3.2-2-2・3.2-2-3）。
     * 終了日が開始日より前なら E2213、ほかの行と1日でも重なれば E2214（引数は重なった最初の行の期間）。
     */
    private void checkPeriod(Long staffId, LocalDate startDate, LocalDate endDate, Long excludeId) {
        if (endDate != null && endDate.isBefore(startDate)) {
            throw new BusinessException("E2213");
        }
        LocalDate to = endDate == null ? OPEN_END : endDate;
        List<StaffWage> overlaps = staffWageRepository.findOverlapping(staffId, startDate, to, excludeId);
        if (!overlaps.isEmpty()) {
            StaffWage first = overlaps.get(0);
            throw new BusinessException("E2214", DateTimeUtil.fullDate(first.getStartDate()),
                    endLabel(first.getEndDate()));
        }
    }

    /** 対象のバイト。ない・role が STAFF でない → 404（20-00 2.3）。 */
    private User findStaff(Long staffId) {
        return userRepository.findByIdAndRole(staffId, Role.STAFF)
                .orElseThrow(() -> new ResourceNotFoundException("staff id=" + staffId));
    }

    /** その人の時給の行。ない・ほかの人の行 → 404。 */
    private StaffWage findWage(Long staffId, Long wageId) {
        return staffWageRepository.findByIdAndUserId(wageId, staffId)
                .orElseThrow(() -> new ResourceNotFoundException("staff wage id=" + wageId));
    }

    private static StaffWageRow toRow(StaffWage wage) {
        return new StaffWageRow(wage.getId(), wage.getStartDate(), DateTimeUtil.fullDate(wage.getStartDate()),
                wage.getEndDate(), endLabel(wage.getEndDate()), wage.getHourlyWage(),
                String.format("%,d円", wage.getHourlyWage()));
    }

    private static String endLabel(LocalDate endDate) {
        return endDate == null ? NO_END_LABEL : DateTimeUtil.fullDate(endDate);
    }

    private static String target(Long staffId) {
        return "user:" + staffId;
    }

    /** 操作ログの detail の期間と時給（例：2026-04-01〜2027-03-31 1100。終わりがなければ 2026-04-01〜 1100）。 */
    private static String describe(LocalDate startDate, LocalDate endDate, int hourlyWage) {
        return startDate + "〜" + (endDate == null ? "" : endDate.toString()) + " " + hourlyWage;
    }
}
