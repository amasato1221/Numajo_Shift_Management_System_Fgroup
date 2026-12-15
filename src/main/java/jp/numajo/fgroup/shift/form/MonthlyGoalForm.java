package jp.numajo.fgroup.shift.form;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * SB-07 給料の月間目標の入力（20-SB-07 2章 No.3・3.2、30-07）。
 */
@Getter
@Setter
@NoArgsConstructor
public class MonthlyGoalForm {

    /** 月間目標（円、1〜9,999,999。null（空）は目標を消す） */
    @Min(value = 1, message = "{E1701}")
    @Max(value = 9999999, message = "{E1701}")
    private Integer monthlyGoal;

    /** 保存のあとに戻る支払月（yyyy-MM。チェックしない。Controller で YearMonth にする） */
    private String payMonth;
}
