package jp.numajo.fgroup.shift.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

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

/**
 * StaffWageService の単体テスト（20-SM-03-1 3章・7章、30-05 3.10、97_テスト計画書 4.1）。
 *
 * <p>
 * Repository と OperationLogService はモックにする。期間の重なりの SQL そのものは
 * WageRepositoryTests と StaffWageFlowTests（本物の DB）で確かめる。
 * 命令網羅・判定条件網羅・条件網羅・複数条件網羅を、下の表で確かめる（97_テスト計画書 3.2）。
 * </p>
 *
 * <pre>
 * 判定の記号
 *   S＝対象のバイトがいる（findByIdAndRole(id, STAFF) が値を返す）
 *   W＝その人の時給の行がある（findByIdAndUserId が値を返す）
 *   C1＝endDate != null        C2＝endDate が startDate より前（C1 が真のときだけ評価）
 *   O＝重なる行が1件以上ある    N＝重なった最初の行の endDate が null
 *   U1＝開始日が同じ  U2＝終了日が同じ（Objects.equals）  U3＝時給が同じ（U1〜U3 の AND で「何もしない」）
 *   R＝表の行が0件
 *
 * 複数条件網羅 1：E2213 の判定（C1 &amp;&amp; C2）
 * No. | C1 | C2 | 結果                     | テスト
 *  a  | 偽 | － | 次へ（重なりの確認）       | 追加_終了日が空_OPEN_ENDで重なりを調べて保存する
 *  b  | 真 | 真 | E2213                    | 追加_終了日が開始日の前日_E2213で保存しない
 *  c  | 真 | 偽 | 次へ（同じ日）             | 追加_終了日が開始日と同じ日_保存する
 *  d  | 真 | 偽 | 次へ（後の日）             | 追加_終了日が開始日より後_保存してdetailに終了日が入る
 *
 * 複数条件網羅 2：「何もしない」の判定（U1 &amp;&amp; U2 &amp;&amp; U3）。短絡評価なので、偽になった所で止まる
 * No. | U1 | U2 | U3 | 結果           | テスト
 *  e  | 真 | 真 | 真 | 何もしない     | 変更_値が全部同じ_上書きもログもしない（終了日 null 同士も含む）
 *  f  | 偽 | － | － | 上書き＋ログ   | 変更_開始日だけ違う_上書きしてログを残す
 *  g  | 真 | 偽 | － | 上書き＋ログ   | 変更_終了日だけ違う_nullから日付に変わる
 *  h  | 真 | 真 | 偽 | 上書き＋ログ   | 変更_時給だけ違う_上書きしてログを残す
 *
 * そのほかの判定（真・偽の両方をテストする）
 *   S：getPage／create／update／delete それぞれで偽→404
 *   W：getRow／update／delete で偽→404、真→続ける
 *   O：create・update で真→E2214（N の真・偽で引数の「（なし）」と日付）、偽→保存
 *   R：getPage で真（空のリスト）・偽（ラベル付きの行）
 *   update の重なりの確認は excludeId＝自分の行ID を渡す（20-SM-03-1 7章 No.7）
 * </pre>
 */
class StaffWageServiceTests {

    private static final Long STAFF_ID = 5L;
    private static final Long WAGE_ID = 50L;
    private static final Long OPERATOR = 9L;
    private static final LocalDate APR1 = LocalDate.of(2026, 4, 1);
    private static final LocalDate SEP30 = LocalDate.of(2026, 9, 30);
    private static final LocalDate MAR31 = LocalDate.of(2027, 3, 31);

    private UserRepository userRepository;
    private StaffWageRepository staffWageRepository;
    private OperationLogService operationLogService;
    private StaffWageService service;
    private User staff;

    @BeforeEach
    void setUp() {
        userRepository = mock(UserRepository.class);
        staffWageRepository = mock(StaffWageRepository.class);
        operationLogService = mock(OperationLogService.class);
        service = new StaffWageService(userRepository, staffWageRepository, operationLogService);
        staff = new User();
        staff.setId(STAFF_ID);
        staff.setName("山田 太郎");
        staff.setRole(Role.STAFF);
        when(userRepository.findByIdAndRole(STAFF_ID, Role.STAFF)).thenReturn(Optional.of(staff));
        when(staffWageRepository.findOverlapping(anyLong(), any(), any(), any())).thenReturn(List.of());
    }

    private StaffWage wage(Long id, LocalDate start, LocalDate end, int hourlyWage) {
        StaffWage w = new StaffWage();
        w.setId(id);
        w.setUser(staff);
        w.setStartDate(start);
        w.setEndDate(end);
        w.setHourlyWage(hourlyWage);
        return w;
    }

    private void givenWage(StaffWage w) {
        when(staffWageRepository.findByIdAndUserId(WAGE_ID, STAFF_ID)).thenReturn(Optional.of(w));
    }

    private String loggedDetail() {
        ArgumentCaptor<String> detail = ArgumentCaptor.forClass(String.class);
        verify(operationLogService).record(eq(OPERATOR), eq(OperationAction.STAFF_WAGE_UPDATE),
                eq("user:" + STAFF_ID), detail.capture());
        return detail.getValue();
    }

    private void verifyNoLog() {
        verify(operationLogService, never()).record(anyLong(), any(), anyString(), anyString());
    }

    // ---------------------------------------------------------------- getPage・getRow

    @Test
    void 画面_時給の行がある_氏名と新しい順の行をラベル付きで返す() {
        when(staffWageRepository.findByUserIdOrderByStartDateDesc(STAFF_ID))
                .thenReturn(List.of(wage(2L, LocalDate.of(2026, 10, 1), null, 1100),
                        wage(1L, APR1, SEP30, 1050)));

        StaffWagePageView page = service.getPage(STAFF_ID);

        assertThat(page.staffId()).isEqualTo(STAFF_ID);
        assertThat(page.staffName()).isEqualTo("山田 太郎");
        assertThat(page.rows()).containsExactly(
                new StaffWageRow(2L, LocalDate.of(2026, 10, 1), "2026年10月1日", null, "（なし）", 1100, "1,100円"),
                new StaffWageRow(1L, APR1, "2026年4月1日", SEP30, "2026年9月30日", 1050, "1,050円"));
    }

    @Test
    void 画面_時給の行が0件_空のリストを返す() {
        when(staffWageRepository.findByUserIdOrderByStartDateDesc(STAFF_ID)).thenReturn(List.of());

        assertThat(service.getPage(STAFF_ID).rows()).isEmpty();
    }

    @Test
    void 画面_対象がバイトでないかいない_404() {
        when(userRepository.findByIdAndRole(7L, Role.STAFF)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getPage(7L)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void 編集する行_その人の行がある_ラベル付きの行を返す() {
        givenWage(wage(WAGE_ID, APR1, MAR31, 99999));

        StaffWageRow row = service.getRow(STAFF_ID, WAGE_ID);

        assertThat(row).isEqualTo(new StaffWageRow(WAGE_ID, APR1, "2026年4月1日", MAR31, "2027年3月31日",
                99999, "99,999円"));
    }

    @Test
    void 編集する行_ほかの人の行かない行_404() {
        when(staffWageRepository.findByIdAndUserId(WAGE_ID, STAFF_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getRow(STAFF_ID, WAGE_ID)).isInstanceOf(ResourceNotFoundException.class);
    }

    // ---------------------------------------------------------------- create

    @Test
    void 追加_対象がバイトでない_404で保存もログもしない() {
        when(userRepository.findByIdAndRole(7L, Role.STAFF)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.create(7L, APR1, null, 1100, OPERATOR))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(staffWageRepository, never()).save(any());
        verifyNoLog();
    }

    @Test
    void 追加_終了日が空_OPEN_ENDで重なりを調べて保存する() {
        service.create(STAFF_ID, APR1, null, 1100, OPERATOR);

        verify(staffWageRepository).findOverlapping(STAFF_ID, APR1, StaffWageService.OPEN_END, null);
        ArgumentCaptor<StaffWage> saved = ArgumentCaptor.forClass(StaffWage.class);
        verify(staffWageRepository).save(saved.capture());
        assertThat(saved.getValue().getUser()).isSameAs(staff);
        assertThat(saved.getValue().getStartDate()).isEqualTo(APR1);
        assertThat(saved.getValue().getEndDate()).isNull();
        assertThat(saved.getValue().getHourlyWage()).isEqualTo(1100);
        assertThat(loggedDetail()).isEqualTo("add 2026-04-01〜 1100");
    }

    @Test
    void 追加_終了日が開始日の前日_E2213で保存しない() {
        assertThatThrownBy(() -> service.create(STAFF_ID, APR1, APR1.minusDays(1), 1100, OPERATOR))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getMessageCode()).isEqualTo("E2213"));
        verify(staffWageRepository, never()).findOverlapping(anyLong(), any(), any(), any());
        verify(staffWageRepository, never()).save(any());
        verifyNoLog();
    }

    @Test
    void 追加_終了日が開始日と同じ日_保存する() {
        service.create(STAFF_ID, APR1, APR1, 1, OPERATOR);

        verify(staffWageRepository).findOverlapping(STAFF_ID, APR1, APR1, null);
        verify(staffWageRepository).save(any());
        assertThat(loggedDetail()).isEqualTo("add 2026-04-01〜2026-04-01 1");
    }

    @Test
    void 追加_終了日が開始日より後_保存してdetailに終了日が入る() {
        service.create(STAFF_ID, APR1, MAR31, 1100, OPERATOR);

        verify(staffWageRepository).findOverlapping(STAFF_ID, APR1, MAR31, null);
        assertThat(loggedDetail()).isEqualTo("add 2026-04-01〜2027-03-31 1100");
    }

    @Test
    void 追加_終わりのない行と重なる_E2214で引数は開始日となし() {
        when(staffWageRepository.findOverlapping(STAFF_ID, LocalDate.of(2026, 10, 1), StaffWageService.OPEN_END,
                null)).thenReturn(List.of(wage(1L, APR1, null, 1050)));

        assertThatThrownBy(() -> service.create(STAFF_ID, LocalDate.of(2026, 10, 1), null, 1100, OPERATOR))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getMessageCode()).isEqualTo("E2214");
                    assertThat(e.getArgs()).containsExactly("2026年4月1日", "（なし）");
                });
        verify(staffWageRepository, never()).save(any());
        verifyNoLog();
    }

    @Test
    void 追加_終わりのある行2つと重なる_E2214で引数は最初の行の期間() {
        when(staffWageRepository.findOverlapping(STAFF_ID, APR1, MAR31, null))
                .thenReturn(List.of(wage(1L, APR1, SEP30, 1050), wage(2L, LocalDate.of(2026, 10, 1), MAR31, 1100)));

        assertThatThrownBy(() -> service.create(STAFF_ID, APR1, MAR31, 1100, OPERATOR))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getArgs()).containsExactly("2026年4月1日", "2026年9月30日"));
        verify(staffWageRepository, never()).save(any());
    }

    // ---------------------------------------------------------------- update

    @Test
    void 変更_対象がバイトでない_404() {
        when(userRepository.findByIdAndRole(7L, Role.STAFF)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.update(7L, WAGE_ID, APR1, null, 1100, OPERATOR))
                .isInstanceOf(ResourceNotFoundException.class);
        verifyNoLog();
    }

    @Test
    void 変更_ほかの人の行かない行_404() {
        when(staffWageRepository.findByIdAndUserId(WAGE_ID, STAFF_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.update(STAFF_ID, WAGE_ID, APR1, null, 1100, OPERATOR))
                .isInstanceOf(ResourceNotFoundException.class);
        verifyNoLog();
    }

    @Test
    void 変更_終了日が開始日の前日_E2213で上書きしない() {
        StaffWage w = wage(WAGE_ID, APR1, null, 1050);
        givenWage(w);

        assertThatThrownBy(() -> service.update(STAFF_ID, WAGE_ID, APR1, APR1.minusDays(1), 1100, OPERATOR))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getMessageCode()).isEqualTo("E2213"));
        assertThat(w.getHourlyWage()).isEqualTo(1050);
        verifyNoLog();
    }

    @Test
    void 変更_ほかの行と重なる_自分を除いて調べE2214で上書きしない() {
        StaffWage w = wage(WAGE_ID, LocalDate.of(2026, 10, 1), null, 1100);
        givenWage(w);
        when(staffWageRepository.findOverlapping(STAFF_ID, SEP30, StaffWageService.OPEN_END, WAGE_ID))
                .thenReturn(List.of(wage(1L, APR1, SEP30, 1050)));

        assertThatThrownBy(() -> service.update(STAFF_ID, WAGE_ID, SEP30, null, 1100, OPERATOR))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getMessageCode()).isEqualTo("E2214");
                    assertThat(e.getArgs()).containsExactly("2026年4月1日", "2026年9月30日");
                });
        assertThat(w.getStartDate()).isEqualTo(LocalDate.of(2026, 10, 1));
        verifyNoLog();
    }

    @Test
    void 変更_値が全部同じ_上書きもログもしない() {
        StaffWage w = wage(WAGE_ID, APR1, null, 1100);
        givenWage(w);

        service.update(STAFF_ID, WAGE_ID, APR1, null, 1100, OPERATOR);

        verify(staffWageRepository).findOverlapping(STAFF_ID, APR1, StaffWageService.OPEN_END, WAGE_ID);
        verifyNoLog();
    }

    @Test
    void 変更_終了日ありで値が全部同じ_上書きもログもしない() {
        givenWage(wage(WAGE_ID, APR1, MAR31, 1100));

        service.update(STAFF_ID, WAGE_ID, APR1, MAR31, 1100, OPERATOR);

        verifyNoLog();
    }

    @Test
    void 変更_開始日だけ違う_上書きしてログを残す() {
        StaffWage w = wage(WAGE_ID, APR1, null, 1100);
        givenWage(w);

        service.update(STAFF_ID, WAGE_ID, LocalDate.of(2026, 5, 1), null, 1100, OPERATOR);

        assertThat(w.getStartDate()).isEqualTo(LocalDate.of(2026, 5, 1));
        assertThat(loggedDetail()).isEqualTo("update 2026-04-01〜 1100 → 2026-05-01〜 1100");
    }

    @Test
    void 変更_終了日だけ違う_nullから日付に変わる() {
        StaffWage w = wage(WAGE_ID, APR1, null, 1100);
        givenWage(w);

        service.update(STAFF_ID, WAGE_ID, APR1, MAR31, 1100, OPERATOR);

        assertThat(w.getEndDate()).isEqualTo(MAR31);
        assertThat(loggedDetail()).isEqualTo("update 2026-04-01〜 1100 → 2026-04-01〜2027-03-31 1100");
    }

    @Test
    void 変更_終了日だけ違う_日付からnullに変わる() {
        StaffWage w = wage(WAGE_ID, APR1, MAR31, 1100);
        givenWage(w);

        service.update(STAFF_ID, WAGE_ID, APR1, null, 1100, OPERATOR);

        assertThat(w.getEndDate()).isNull();
        assertThat(loggedDetail()).isEqualTo("update 2026-04-01〜2027-03-31 1100 → 2026-04-01〜 1100");
    }

    @Test
    void 変更_時給だけ違う_上書きしてログを残す() {
        StaffWage w = wage(WAGE_ID, APR1, MAR31, 1100);
        givenWage(w);

        service.update(STAFF_ID, WAGE_ID, APR1, MAR31, 1200, OPERATOR);

        assertThat(w.getHourlyWage()).isEqualTo(1200);
        assertThat(loggedDetail()).isEqualTo("update 2026-04-01〜2027-03-31 1100 → 2026-04-01〜2027-03-31 1200");
    }

    // ---------------------------------------------------------------- delete

    @Test
    void 削除_対象がバイトでない_404() {
        when(userRepository.findByIdAndRole(7L, Role.STAFF)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.delete(7L, WAGE_ID, OPERATOR)).isInstanceOf(ResourceNotFoundException.class);
        verify(staffWageRepository, never()).delete(any());
    }

    @Test
    void 削除_ほかの人の行かない行_404() {
        when(staffWageRepository.findByIdAndUserId(WAGE_ID, STAFF_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.delete(STAFF_ID, WAGE_ID, OPERATOR))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(staffWageRepository, never()).delete(any());
        verifyNoLog();
    }

    @Test
    void 削除_終わりのない行_消してdeleteのログを残す() {
        StaffWage w = wage(WAGE_ID, APR1, null, 1100);
        givenWage(w);

        service.delete(STAFF_ID, WAGE_ID, OPERATOR);

        verify(staffWageRepository).delete(w);
        assertThat(loggedDetail()).isEqualTo("delete 2026-04-01〜 1100");
    }

    @Test
    void 削除_終わりのある行_detailに終了日が入る() {
        givenWage(wage(WAGE_ID, APR1, MAR31, 1100));

        service.delete(STAFF_ID, WAGE_ID, OPERATOR);

        assertThat(loggedDetail()).isEqualTo("delete 2026-04-01〜2027-03-31 1100");
    }

    @Test
    void 定数_OPEN_ENDはMySQLのDATEの最大値() {
        assertThat(StaffWageService.OPEN_END).isEqualTo(LocalDate.of(9999, 12, 31));
    }
}
