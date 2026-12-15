package jp.numajo.fgroup.shift.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import jp.numajo.fgroup.shift.constant.OperationAction;
import jp.numajo.fgroup.shift.entity.StoreSetting;
import jp.numajo.fgroup.shift.repository.StoreSettingRepository;

/**
 * StoreSettingService の単体テスト（20-SM-09 2.1・2.2 第1.2版）。
 *
 * <pre>
 * 組み合わせ表：update の「値が今と同じか」
 * 判定：A 店舗名が同じ && B 表示が同じ && C 残業の割増率が同じ && D 深夜の割増率が同じ
 * すべて真（No.1）のときだけ何もしない。ほかの15通りは保存して操作ログを残す。
 * No. | A B C D | 結果           No. | A B C D | 結果
 *  1  | 真真真真| 何もしない      9  | 偽真真真| 保存
 *  2  | 真真真偽| 保存           10  | 偽真真偽| 保存
 *  3  | 真真偽真| 保存           11  | 偽真偽真| 保存
 *  4  | 真真偽偽| 保存           12  | 偽真偽偽| 保存
 *  5  | 真偽真真| 保存           13  | 偽偽真真| 保存
 *  6  | 真偽真偽| 保存           14  | 偽偽真偽| 保存
 *  7  | 真偽偽真| 保存           15  | 偽偽偽真| 保存
 *  8  | 真偽偽偽| 保存           16  | 偽偽偽偽| 保存
 * 短絡評価で後ろの条件を見ない組み合わせもあるが、16通りすべてをテストする（複数条件網羅）。
 * No.2・3 は「割増率だけを変えても保存する」（20-SM-09 6章 No.10）。
 *
 * 判定条件網羅：get の「id=1 の行があるか」（ある／ない）。
 * </pre>
 */
@ExtendWith(MockitoExtension.class)
class StoreSettingServiceTests {

    private static final String NAME = "セブンイレブン 三島駅西通り店";

    @Mock
    private StoreSettingRepository storeSettingRepository;

    @Mock
    private OperationLogService operationLogService;

    @InjectMocks
    private StoreSettingService storeSettingService;

    /** 今の店舗設定（店舗名 NAME、表示 ON、割増率 25・25）を用意する。 */
    private StoreSetting setting() {
        StoreSetting s = new StoreSetting();
        s.setId((byte) 1);
        s.setStoreName(NAME);
        s.setShowOthersShifts(true);
        s.setOvertimePremiumPercent(25);
        s.setNightPremiumPercent(25);
        when(storeSettingRepository.findById((byte) 1)).thenReturn(Optional.of(s));
        return s;
    }

    @Test
    void get_id1の行を返す() {
        StoreSetting s = setting();

        StoreSetting actual = storeSettingService.get();

        assertThat(actual).isSameAs(s);
    }

    @Test
    void get_行がなければIllegalStateException() {
        when(storeSettingRepository.findById((byte) 1)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> storeSettingService.get()).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void update_No1_4つとも同じなら何もしない() {
        StoreSetting s = setting();

        storeSettingService.update(NAME, true, 25, 25, 10L);

        assertThat(s.getStoreName()).isEqualTo(NAME);
        assertThat(s.isShowOthersShifts()).isTrue();
        assertThat(s.getOvertimePremiumPercent()).isEqualTo(25);
        assertThat(s.getNightPremiumPercent()).isEqualTo(25);
        verify(operationLogService, never()).record(any(), any(), anyString(), anyString());
    }

    /**
     * 組み合わせ表の No.2〜16。各条件が偽のときは値を変えて渡す
     * （A 偽＝店舗名「新しい店」、B 偽＝表示 OFF、C 偽＝残業 30、D 偽＝深夜 40）。
     */
    @ParameterizedTest(name = "No.{0} 店舗名同じ={1} 表示同じ={2} 残業同じ={3} 深夜同じ={4}")
    @CsvSource({
            "2,  true,  true,  true,  false",
            "3,  true,  true,  false, true",
            "4,  true,  true,  false, false",
            "5,  true,  false, true,  true",
            "6,  true,  false, true,  false",
            "7,  true,  false, false, true",
            "8,  true,  false, false, false",
            "9,  false, true,  true,  true",
            "10, false, true,  true,  false",
            "11, false, true,  false, true",
            "12, false, true,  false, false",
            "13, false, false, true,  true",
            "14, false, false, true,  false",
            "15, false, false, false, true",
            "16, false, false, false, false" })
    void update_どれか1つでも違えば保存して操作ログ(int no, boolean sameName, boolean sameShow,
            boolean sameOvertime, boolean sameNight) {
        StoreSetting s = setting();
        String name = sameName ? NAME : "新しい店";
        boolean show = sameShow;
        int overtime = sameOvertime ? 25 : 30;
        int night = sameNight ? 25 : 40;

        storeSettingService.update(name, show, overtime, night, 10L);

        assertThat(s.getStoreName()).isEqualTo(name);
        assertThat(s.isShowOthersShifts()).isEqualTo(show);
        assertThat(s.getOvertimePremiumPercent()).isEqualTo(overtime);
        assertThat(s.getNightPremiumPercent()).isEqualTo(night);
        verify(operationLogService).record(10L, OperationAction.STORE_SETTING_UPDATE, "store_settings:1",
                "storeName=" + name + ", showOthersShifts=" + show + ", overtimePremiumPercent=" + overtime
                        + ", nightPremiumPercent=" + night);
    }

    @Test
    void update_残業の割増率を30に変えると操作ログのdetailに30が入る() {
        setting();

        storeSettingService.update(NAME, true, 30, 25, 10L);

        verify(operationLogService).record(10L, OperationAction.STORE_SETTING_UPDATE, "store_settings:1",
                "storeName=" + NAME + ", showOthersShifts=true, overtimePremiumPercent=30, nightPremiumPercent=25");
    }
}
