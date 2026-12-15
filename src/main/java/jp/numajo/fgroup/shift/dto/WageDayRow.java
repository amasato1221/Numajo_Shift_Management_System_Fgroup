package jp.numajo.fgroup.shift.dto;

import java.time.LocalDate;

/**
 * SB-07 給料の内訳の1行（1日分。20-SB-07 2章 No.7、30-07）。
 *
 * @param workDate        勤務日
 * @param workDateLabel   勤務日の表示・月日と曜日（例：11/16(月)）
 * @param shiftLabel      シフト（☀日勤、☾夕勤、時間指定 13:00〜22:00。2つあれば「・」でつなぐ）
 * @param workMinutes     実働（分）
 * @param workLabel       実働の表示（例：8時間00分。0分は「－」）
 * @param overtimeMinutes 残業（分）
 * @param overtimeLabel   残業の表示
 * @param nightMinutes    深夜の実働（分）
 * @param nightLabel      深夜の表示
 * @param hourlyWage      時給（円。時給がない日は null）
 * @param hourlyWageLabel 時給の表示（例：1,100円。時給がない日は「未設定」）
 * @param amount          その日の金額（1円未満を切り捨て）
 * @param amountLabel     金額の表示（例：8,800円）
 * @param finished        その日の割当がすべて終わっているか（済／予定）
 */
public record WageDayRow(LocalDate workDate, String workDateLabel, String shiftLabel, int workMinutes,
        String workLabel, int overtimeMinutes, String overtimeLabel, int nightMinutes, String nightLabel,
        Integer hourlyWage, String hourlyWageLabel, long amount, String amountLabel, boolean finished) {
}
