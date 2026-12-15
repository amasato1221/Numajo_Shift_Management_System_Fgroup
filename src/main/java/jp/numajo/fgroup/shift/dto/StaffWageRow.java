package jp.numajo.fgroup.shift.dto;

import java.time.LocalDate;

/**
 * 時給の表の1行（SM-03-1。30-07 4章）。
 *
 * @param id              時給の行のID
 * @param startDate       適用開始日
 * @param startDateLabel  適用開始日の表示（例：2026年4月1日）
 * @param endDate         適用終了日（null＝終わりなし）
 * @param endDateLabel    適用終了日の表示（null なら「（なし）」）
 * @param hourlyWage      時給（円）
 * @param hourlyWageLabel 時給の表示（例：1,100円）
 */
public record StaffWageRow(Long id, LocalDate startDate, String startDateLabel, LocalDate endDate,
        String endDateLabel, int hourlyWage, String hourlyWageLabel) {
}
