package jp.numajo.fgroup.shift.form;

import java.time.LocalDate;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.format.annotation.DateTimeFormat.ISO;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * 時給の追加・変更フォーム（SM-03-1。30-07 3章）。
 */
@Getter
@Setter
@NoArgsConstructor
public class StaffWageForm {

    /** 適用開始日 */
    @NotNull(message = "{E2210}")
    @DateTimeFormat(iso = ISO.DATE)
    private LocalDate startDate;

    /** 適用終了日（空＝終わりを決めない。開始日より前かは Service で E2213） */
    @DateTimeFormat(iso = ISO.DATE)
    private LocalDate endDate;

    /** 時給（円） */
    @NotNull(message = "{E2211}")
    @Min(value = 1, message = "{E2212}")
    @Max(value = 99999, message = "{E2212}")
    private Integer hourlyWage;
}
