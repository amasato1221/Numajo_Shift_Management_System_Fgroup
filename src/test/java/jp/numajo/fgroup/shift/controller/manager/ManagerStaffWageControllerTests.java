package jp.numajo.fgroup.shift.controller.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.BindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.servlet.view.InternalResourceViewResolver;

import jakarta.validation.ConstraintViolation;
import jp.numajo.fgroup.shift.constant.Role;
import jp.numajo.fgroup.shift.controller.common.GlobalModelAdvice;
import jp.numajo.fgroup.shift.dto.StaffWagePageView;
import jp.numajo.fgroup.shift.dto.StaffWageRow;
import jp.numajo.fgroup.shift.entity.StoreSetting;
import jp.numajo.fgroup.shift.entity.User;
import jp.numajo.fgroup.shift.exception.BusinessException;
import jp.numajo.fgroup.shift.form.StaffWageForm;
import jp.numajo.fgroup.shift.security.LoginUser;
import jp.numajo.fgroup.shift.service.NotificationService;
import jp.numajo.fgroup.shift.service.StaffWageService;
import jp.numajo.fgroup.shift.service.StoreSettingService;

/**
 * ManagerStaffWageController（SM-03-1）のテスト（20-SM-03-1 3章・7章 No.1〜3、97_テスト計画書 4.2）。
 *
 * <p>
 * StaffWageService はモックにし、MockMvc（standalone）で、入力チェック・業務エラーの付け先・再表示・フラッシュ・
 * リダイレクト先を確かめる。画面（HTML）の描画と本物の DB は StaffWageFlowTests で確かめる。
 * </p>
 *
 * <pre>
 * 判定                                         | 真                              | 偽
 * show    editId != null                       | getRow の値を入れた変更の形       | 空のフォーム・editId は null
 * create  bindingResult.hasErrors()            | サービスを呼ばず再表示            | サービスを呼ぶ
 * create  catch BusinessException              | 項目のエラーにして再表示          | I2206 でリダイレクト
 * update  bindingResult.hasErrors()            | editId を入れて再表示             | サービスを呼ぶ
 * update  catch BusinessException              | 項目のエラーにして再表示          | I2207 でリダイレクト
 * rejectBusinessError  コードが E2214          | startDate に付ける（引数つき）    | endDate に付ける（E2213）
 *
 * 組み合わせ表：入力チェック（適用開始日 × 時給。97_テスト計画書 3.2。適用終了日には入力チェックがない）
 * No. | 適用開始日 | 時給                 | 結果
 *  1  | 空         | 空                   | E2210・E2211（7章 No.1）
 *  2  | 空         | 正しい               | E2210 だけ
 *  3  | 正しい     | 空                   | E2211 だけ
 *  4  | 正しい     | 0／100000             | E2212（7章 No.2）
 *  5  | 正しい     | 1／99999              | 通る（7章 No.2）
 * </pre>
 */
class ManagerStaffWageControllerTests {

    private static final String VIEW = "manager/staff-wages";
    private static final String BASE = "/manager/staff/5/wages";
    private static final Long STAFF_ID = 5L;
    private static final Long OPERATOR = 9L;
    private static final LocalDate APR1 = LocalDate.of(2026, 4, 1);

    private StaffWageService staffWageService;
    private MockMvc mvc;
    private StaffWagePageView page;

    @BeforeEach
    void setUp() {
        staffWageService = mock(StaffWageService.class);
        StoreSettingService storeSettingService = mock(StoreSettingService.class);
        NotificationService notificationService = mock(NotificationService.class);
        StoreSetting setting = new StoreSetting();
        setting.setStoreName("テスト店");
        setting.setShowOthersShifts(true);
        when(storeSettingService.get()).thenReturn(setting);
        page = new StaffWagePageView(STAFF_ID, "山田 太郎", List.of());
        when(staffWageService.getPage(STAFF_ID)).thenReturn(page);
        mvc = MockMvcBuilders.standaloneSetup(new ManagerStaffWageController(staffWageService))
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .setControllerAdvice(new GlobalModelAdvice(storeSettingService, notificationService))
                .setViewResolvers(new InternalResourceViewResolver("/templates/", ".html"))
                .build();
        User u = new User();
        u.setId(OPERATOR);
        u.setLoginId("boss");
        u.setRole(Role.MANAGER);
        u.setActive(true);
        LoginUser loginUser = new LoginUser(u, false);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(loginUser, null, loginUser.getAuthorities()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private static BindingResult binding(MvcResult result) {
        return (BindingResult) result.getModelAndView().getModel()
                .get(BindingResult.MODEL_KEY_PREFIX + "staffWageForm");
    }

    /** 項目の入力チェックのエラーのメッセージコード（"{E2210}" の E2210）。 */
    private static List<String> messageCodes(MvcResult result, String field) {
        return binding(result).getFieldErrors(field).stream()
                .map(e -> e.unwrap(ConstraintViolation.class).getMessageTemplate())
                .map(t -> t.substring(1, t.length() - 1))
                .toList();
    }

    // ---------------------------------------------------------------- 表示

    @Test
    void 表示_editIdなし_空のフォームで追加の形になる() throws Exception {
        MvcResult result = mvc.perform(get(BASE))
                .andExpect(status().isOk())
                .andExpect(view().name(VIEW))
                .andExpect(model().attribute("page", page))
                .andExpect(model().attribute("editId", (Object) null))
                .andReturn();

        StaffWageForm form = (StaffWageForm) result.getModelAndView().getModel().get("staffWageForm");
        assertThat(form.getStartDate()).isNull();
        assertThat(form.getEndDate()).isNull();
        assertThat(form.getHourlyWage()).isNull();
        verify(staffWageService, never()).getRow(anyLong(), anyLong());
    }

    @Test
    void 表示_editIdあり_その行の値を入れた変更の形になる() throws Exception {
        LocalDate end = LocalDate.of(2027, 3, 31);
        when(staffWageService.getRow(STAFF_ID, 50L))
                .thenReturn(new StaffWageRow(50L, APR1, "2026年4月1日", end, "2027年3月31日", 1100, "1,100円"));

        MvcResult result = mvc.perform(get(BASE).param("editId", "50"))
                .andExpect(view().name(VIEW))
                .andExpect(model().attribute("editId", 50L))
                .andReturn();

        StaffWageForm form = (StaffWageForm) result.getModelAndView().getModel().get("staffWageForm");
        assertThat(form.getStartDate()).isEqualTo(APR1);
        assertThat(form.getEndDate()).isEqualTo(end);
        assertThat(form.getHourlyWage()).isEqualTo(1100);
    }

    // ---------------------------------------------------------------- 追加：入力チェック

    @Test
    void 追加_No1全項目が空_E2210とE2211で再表示しサービスを呼ばない() throws Exception {
        MvcResult result = mvc.perform(post(BASE).param("startDate", "").param("endDate", "")
                .param("hourlyWage", ""))
                .andExpect(status().isOk())
                .andExpect(view().name(VIEW))
                .andExpect(model().attribute("page", page))
                .andExpect(model().attribute("editId", (Object) null))
                .andReturn();

        assertThat(messageCodes(result, "startDate")).containsExactly("E2210");
        assertThat(messageCodes(result, "hourlyWage")).containsExactly("E2211");
        assertThat(binding(result).hasFieldErrors("endDate")).isFalse();
        verify(staffWageService, never()).create(anyLong(), any(), any(), anyInt(), anyLong());
    }

    @Test
    void 追加_No2開始日だけ空_E2210だけ() throws Exception {
        MvcResult result = mvc.perform(post(BASE).param("hourlyWage", "1100"))
                .andExpect(view().name(VIEW)).andReturn();

        assertThat(messageCodes(result, "startDate")).containsExactly("E2210");
        assertThat(binding(result).hasFieldErrors("hourlyWage")).isFalse();
    }

    @Test
    void 追加_No3時給だけ空_E2211だけ() throws Exception {
        MvcResult result = mvc.perform(post(BASE).param("startDate", "2026-04-01"))
                .andExpect(view().name(VIEW)).andReturn();

        assertThat(binding(result).hasFieldErrors("startDate")).isFalse();
        assertThat(messageCodes(result, "hourlyWage")).containsExactly("E2211");
    }

    @Test
    void 追加_No4時給が0と100000_E2212() throws Exception {
        for (String value : List.of("0", "100000")) {
            MvcResult result = mvc.perform(post(BASE).param("startDate", "2026-04-01").param("hourlyWage", value))
                    .andExpect(view().name(VIEW)).andReturn();

            assertThat(messageCodes(result, "hourlyWage")).as(value).containsExactly("E2212");
        }
        verify(staffWageService, never()).create(anyLong(), any(), any(), anyInt(), anyLong());
    }

    @Test
    void 追加_No5時給が1と99999_通ってI2206で一覧へ戻る() throws Exception {
        for (int value : List.of(1, 99999)) {
            mvc.perform(post(BASE).param("startDate", "2026-04-01").param("endDate", "")
                    .param("hourlyWage", String.valueOf(value)))
                    .andExpect(redirectedUrl(BASE))
                    .andExpect(flash().attribute("successMessage", "I2206"));

            verify(staffWageService).create(STAFF_ID, APR1, null, value, OPERATOR);
        }
    }

    @Test
    void 追加_終了日あり_サービスに終了日を渡す() throws Exception {
        mvc.perform(post(BASE).param("startDate", "2026-04-01").param("endDate", "2027-03-31")
                .param("hourlyWage", "1100"))
                .andExpect(redirectedUrl(BASE));

        verify(staffWageService).create(STAFF_ID, APR1, LocalDate.of(2027, 3, 31), 1100, OPERATOR);
    }

    // ---------------------------------------------------------------- 追加：業務エラー

    @Test
    void 追加_E2213_適用終了日のエラーにして入れた値のまま再表示する() throws Exception {
        doThrow(new BusinessException("E2213")).when(staffWageService)
                .create(STAFF_ID, APR1, APR1.minusDays(1), 1100, OPERATOR);

        MvcResult result = mvc.perform(post(BASE).param("startDate", "2026-04-01").param("endDate", "2026-03-31")
                .param("hourlyWage", "1100"))
                .andExpect(status().isOk())
                .andExpect(view().name(VIEW))
                .andExpect(model().attribute("page", page))
                .andExpect(model().attribute("editId", (Object) null))
                .andReturn();

        FieldError error = binding(result).getFieldError("endDate");
        assertThat(error.getCode()).isEqualTo("E2213");
        assertThat(binding(result).hasFieldErrors("startDate")).isFalse();
        StaffWageForm form = (StaffWageForm) result.getModelAndView().getModel().get("staffWageForm");
        assertThat(form.getHourlyWage()).isEqualTo(1100);
    }

    @Test
    void 追加_E2214_適用開始日のエラーにして引数を渡す() throws Exception {
        doThrow(new BusinessException("E2214", "2026年4月1日", "（なし）")).when(staffWageService)
                .create(STAFF_ID, LocalDate.of(2026, 10, 1), null, 1100, OPERATOR);

        MvcResult result = mvc.perform(post(BASE).param("startDate", "2026-10-01").param("hourlyWage", "1100"))
                .andExpect(view().name(VIEW)).andReturn();

        FieldError error = binding(result).getFieldError("startDate");
        assertThat(error.getCode()).isEqualTo("E2214");
        assertThat(error.getArguments()).containsExactly("2026年4月1日", "（なし）");
        assertThat(binding(result).hasFieldErrors("endDate")).isFalse();
    }

    // ---------------------------------------------------------------- 変更

    @Test
    void 変更_入力チェックのエラー_editIdを入れて再表示しサービスを呼ばない() throws Exception {
        MvcResult result = mvc.perform(post(BASE + "/50").param("startDate", "2026-04-01").param("hourlyWage", "0"))
                .andExpect(view().name(VIEW))
                .andExpect(model().attribute("page", page))
                .andExpect(model().attribute("editId", 50L))
                .andReturn();

        assertThat(messageCodes(result, "hourlyWage")).containsExactly("E2212");
        verify(staffWageService, never()).update(anyLong(), anyLong(), any(), any(), anyInt(), anyLong());
    }

    @Test
    void 変更_成功_I2207で一覧へ戻る() throws Exception {
        mvc.perform(post(BASE + "/50").param("startDate", "2026-04-01").param("endDate", "2027-03-31")
                .param("hourlyWage", "1200"))
                .andExpect(redirectedUrl(BASE))
                .andExpect(flash().attribute("successMessage", "I2207"));

        verify(staffWageService).update(STAFF_ID, 50L, APR1, LocalDate.of(2027, 3, 31), 1200, OPERATOR);
    }

    @Test
    void 変更_E2214_適用開始日のエラーにしてeditIdを入れて再表示する() throws Exception {
        doThrow(new BusinessException("E2214", "2026年4月1日", "2026年9月30日")).when(staffWageService)
                .update(STAFF_ID, 50L, LocalDate.of(2026, 9, 30), null, 1100, OPERATOR);

        MvcResult result = mvc.perform(post(BASE + "/50").param("startDate", "2026-09-30").param("hourlyWage", "1100"))
                .andExpect(view().name(VIEW))
                .andExpect(model().attribute("editId", 50L))
                .andReturn();

        assertThat(binding(result).getFieldError("startDate").getCode()).isEqualTo("E2214");
    }

    @Test
    void 変更_E2213_適用終了日のエラーにしてeditIdを入れて再表示する() throws Exception {
        doThrow(new BusinessException("E2213")).when(staffWageService)
                .update(STAFF_ID, 50L, APR1, APR1.minusDays(1), 1100, OPERATOR);

        MvcResult result = mvc.perform(post(BASE + "/50").param("startDate", "2026-04-01")
                .param("endDate", "2026-03-31").param("hourlyWage", "1100"))
                .andExpect(view().name(VIEW))
                .andExpect(model().attribute("editId", 50L))
                .andReturn();

        assertThat(binding(result).getFieldError("endDate").getCode()).isEqualTo("E2213");
    }

    // ---------------------------------------------------------------- 削除

    @Test
    void 削除_I2208で一覧へ戻る() throws Exception {
        mvc.perform(post(BASE + "/50/delete"))
                .andExpect(redirectedUrl(BASE))
                .andExpect(flash().attribute("successMessage", "I2208"));

        verify(staffWageService).delete(STAFF_ID, 50L, OPERATOR);
    }
}
