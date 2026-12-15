package jp.numajo.fgroup.shift.form;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * SM-09 店舗設定の入力（20-SM-09 1章、30-07）。
 */
@Getter
@Setter
@NoArgsConstructor
public class StoreSettingForm {

    /** 店舗名 */
    @NotBlank(message = "{E2901}")
    @Size(max = 50, message = "{E2902}")
    private String storeName;

    /** ほかの人のシフトを表示するか（チェックを外すと hidden の _showOthersShifts により false になる） */
    private boolean showOthersShifts;

    /** 残業の割増率（%、25〜100。SB-07 の給料の計算に使う） */
    @NotNull(message = "{E2903}")
    @Min(value = 25, message = "{E2904}")
    @Max(value = 100, message = "{E2904}")
    private Integer overtimePremiumPercent;

    /** 深夜の割増率（%、25〜100。SB-07 の給料の計算に使う） */
    @NotNull(message = "{E2905}")
    @Min(value = 25, message = "{E2906}")
    @Max(value = 100, message = "{E2906}")
    private Integer nightPremiumPercent;
}
