package jp.numajo.fgroup.shift.controller.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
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

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.BindingResult;

import jp.numajo.fgroup.shift.constant.Role;
import jp.numajo.fgroup.shift.controller.common.GlobalModelAdvice;
import jp.numajo.fgroup.shift.entity.StoreSetting;
import jp.numajo.fgroup.shift.entity.User;
import jp.numajo.fgroup.shift.form.StoreSettingForm;
import jp.numajo.fgroup.shift.security.LoginUser;
import jp.numajo.fgroup.shift.service.NotificationService;
import jp.numajo.fgroup.shift.service.StoreSettingService;

/**
 * ManagerSettingController（SM-09）の単体テスト（20-SM-09 6章 No.1・2・6、97_テスト計画書 4.2）。
 *
 * <p>
 * StoreSettingService はモックにし、MockMvc（standalone）で、入力チェック・画面の振り分け・フラッシュ・リダイレクト先を確かめる。
 * 入力の前後の空白を取る処理（StringTrimmerEditor）は、本物の GlobalModelAdvice を組み込んで確かめる。
 * 画面（HTML）の描画・DB への保存・操作ログ・権限は、ManagerSettingFlowTests で確かめる。
 * </p>
 *
 * <pre>
 * 判定                            | 条件                                         | テスト
 * bindingResult.hasErrors()       | 真：入力エラーで再表示、偽：保存してリダイレクト | 下の表の4行
 *   （条件）@NotBlank に違反       | 店舗名が null・空・空白だけ                   |
 *   （条件）@Size(max=50) に違反   | 店舗名が51文字以上                            |
 *
 * 複数条件（NotBlank違反, Size違反） | 結果                    | テスト
 * （偽, 偽）                        | 保存（50文字・1文字）    | 店舗名が50文字・1文字_保存できる
 * （偽, 真）                        | E2902                   | 店舗名が51文字_E2902
 * （真, 偽）                        | E2901                   | 店舗名が空・空白だけ・送られない_E2901
 * （真, 真）                        | 起きない（空白を取ると0文字になり51文字以上にならない） | 空白だけ51文字_E2901だけになる
 *
 * 割増率（残業・深夜それぞれ。第1.2版）の条件     | テスト
 * （条件）@NotNull に違反（空）                  | No7_割増率が空_E2903とE2905
 * （条件）@Min(25) に違反（24）                  | No8_割増率が24と101（24）
 * （条件）@Max(100) に違反（101）                | No8_割増率が24と101（101）
 * すべて違反しない（25・100・30）                | No8_割増率が25と100と30_その値で保存する
 * 数字でない（型の変換エラー）                    | 割増率が数字でない_型の変換エラー
 * （空のときは値がないので Min・Max は同時に違反しない。24 と 101 は Min と Max の片方だけが違反する）
 *
 * 判定                            | 条件                                         | テスト
 * setting.getUpdatedAt() == null  | 真：updatedAtLabel は null、偽：日時の文字     | 最終更新_日時あり・null（表示・再表示）
 * </pre>
 */
class ManagerSettingControllerTests {

    private static final String FORM = "storeSettingForm";

    private StoreSettingService storeSettingService;
    private MockMvc mvc;
    private StoreSetting setting;

    @BeforeEach
    void setUp() {
        storeSettingService = mock(StoreSettingService.class);
        NotificationService notificationService = mock(NotificationService.class);
        setting = new StoreSetting();
        setting.setId((byte) 1);
        setting.setStoreName("テスト店");
        setting.setShowOthersShifts(true);
        setting.setOvertimePremiumPercent(25);
        setting.setNightPremiumPercent(25);
        setting.setUpdatedAt(LocalDateTime.of(2026, 1, 5, 9, 3));
        when(storeSettingService.get()).thenReturn(setting);
        mvc = MockMvcBuilders.standaloneSetup(new ManagerSettingController(storeSettingService))
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .setControllerAdvice(new GlobalModelAdvice(storeSettingService, notificationService))
                .build();
        User u = new User();
        u.setId(5L);
        u.setLoginId("manager1");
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

    // ---------------------------------------------------------------- 部品

    private static List<String> codes(MvcResult result) {
        return codes(result, "storeName");
    }

    private static List<String> codes(MvcResult result, String field) {
        BindingResult binding = (BindingResult) result.getModelAndView().getModel()
                .get(BindingResult.MODEL_KEY_PREFIX + FORM);
        return binding.getFieldErrors(field).stream().map(e -> e.getCode()).toList();
    }

    /** 保存の POST。割増率は既定値の 25・25 を入れておく（割増率のテストでは param で上書きする）。 */
    private static MockHttpServletRequestBuilder save() {
        return post("/manager/settings").param("overtimePremiumPercent", "25").param("nightPremiumPercent", "25");
    }

    private void assertNotSaved(MvcResult result) {
        assertThat(result.getModelAndView().getViewName()).isEqualTo("manager/settings");
        assertThat(result.getModelAndView().getModel().get("setting")).isSameAs(setting);
        assertThat(result.getModelAndView().getModel().get("updatedAtLabel")).isEqualTo("2026/01/05 09:03");
        verify(storeSettingService, never()).update(anyString(), anyBoolean(), anyInt(), anyInt(), anyLong());
    }

    // ---------------------------------------------------------------- 2.1 初期表示

    @ParameterizedTest(name = "表示する設定が {0} のとき、スイッチも {0}")
    @CsvSource({ "true", "false" })
    void 画面を表示する_今の設定をフォームに入れて店舗設定画面になる(boolean show) throws Exception {
        setting.setShowOthersShifts(show);

        MvcResult result = mvc.perform(get("/manager/settings"))
                .andExpect(status().isOk())
                .andExpect(view().name("manager/settings"))
                .andExpect(model().attribute("setting", setting))
                .andReturn();

        StoreSettingForm form = (StoreSettingForm) result.getModelAndView().getModel().get(FORM);
        assertThat(form.getStoreName()).isEqualTo("テスト店");
        assertThat(form.getOvertimePremiumPercent()).isEqualTo(25);
        assertThat(form.getNightPremiumPercent()).isEqualTo(25);
        assertThat(form.isShowOthersShifts()).isEqualTo(show);
    }

    @Test
    void 最終更新_日時あり_日時の形でupdatedAtLabelに入れる() throws Exception {
        mvc.perform(get("/manager/settings"))
                .andExpect(model().attribute("updatedAtLabel", "2026/01/05 09:03"));
    }

    @Test
    void 最終更新_null_updatedAtLabelもnull() throws Exception {
        setting.setUpdatedAt(null);

        MvcResult result = mvc.perform(get("/manager/settings")).andReturn();

        assertThat(result.getModelAndView().getModel()).containsEntry("updatedAtLabel", null);
    }

    @Test
    void 最終更新_null_入力エラーの再表示でもupdatedAtLabelはnull() throws Exception {
        setting.setUpdatedAt(null);

        MvcResult result = mvc.perform(save().param("storeName", "")).andReturn();

        assertThat(result.getModelAndView().getViewName()).isEqualTo("manager/settings");
        assertThat(result.getModelAndView().getModel()).containsEntry("updatedAtLabel", null);
    }

    // ---------------------------------------------------------------- No.1 店舗名が空・空白だけ

    @ParameterizedTest(name = "No.1 店舗名「{0}」は E2901")
    @CsvSource(value = { "''", "'   '", "'　'" }, quoteCharacter = '\'')
    void 店舗名が空や空白だけ_E2901で再表示し保存しない(String name) throws Exception {
        MvcResult result = mvc.perform(save().param("storeName", name)
                .param("showOthersShifts", "true"))
                .andExpect(status().isOk())
                .andReturn();

        assertThat(codes(result)).containsExactly("NotBlank");
        assertNotSaved(result);
    }

    @Test
    void 店舗名が送られない_E2901で再表示し保存しない() throws Exception {
        MvcResult result = mvc.perform(save().param("_showOthersShifts", "on"))
                .andReturn();

        assertThat(codes(result)).containsExactly("NotBlank");
        assertNotSaved(result);
    }

    @Test
    void 空白だけ51文字_空白を取るとE2901だけになる() throws Exception {
        MvcResult result = mvc.perform(save().param("storeName", " ".repeat(51)))
                .andReturn();

        assertThat(codes(result)).containsExactly("NotBlank");
        assertNotSaved(result);
    }

    // ---------------------------------------------------------------- No.2 50文字／51文字

    @ParameterizedTest(name = "No.2 店舗名が{0}文字なら保存できる")
    @CsvSource({ "1", "50" })
    void 店舗名が50文字と1文字_保存してI2901で店舗設定へ戻る(int length) throws Exception {
        String name = "あ".repeat(length);

        mvc.perform(save().param("storeName", name).param("showOthersShifts", "true")
                .param("_showOthersShifts", "on"))
                .andExpect(redirectedUrl("/manager/settings"))
                .andExpect(flash().attribute("successMessage", "I2901"));

        verify(storeSettingService).update(name, true, 25, 25, 5L);
    }

    @Test
    void 店舗名が51文字_E2902で再表示し保存しない() throws Exception {
        MvcResult result = mvc.perform(save().param("storeName", "あ".repeat(51)))
                .andReturn();

        assertThat(codes(result)).containsExactly("Size");
        assertNotSaved(result);
    }

    // ---------------------------------------------------------------- スイッチ・空白を取る

    @Test
    void スイッチを外して保存する_hiddenだけ送られてfalseで保存する() throws Exception {
        mvc.perform(save().param("storeName", "新しい店").param("_showOthersShifts", "on"))
                .andExpect(redirectedUrl("/manager/settings"));

        verify(storeSettingService).update("新しい店", false, 25, 25, 5L);
    }

    @Test
    void 店舗名の前後に半角空白がある_空白を取って保存する() throws Exception {
        mvc.perform(save().param("storeName", "  新しい店  ").param("showOthersShifts", "true"))
                .andExpect(redirectedUrl("/manager/settings"));

        verify(storeSettingService).update("新しい店", true, 25, 25, 5L);
    }

    // ---------------------------------------------------------------- No.6 何も変えずに保存

    @Test
    void 何も変えずに保存する_I2901は出る() throws Exception {
        mvc.perform(save().param("storeName", "テスト店").param("showOthersShifts", "true"))
                .andExpect(redirectedUrl("/manager/settings"))
                .andExpect(flash().attribute("successMessage", "I2901"));

        // 同じ値のときに操作ログを残さないことは StoreSettingServiceTests と ManagerSettingFlowTests で確かめる
        verify(storeSettingService).update("テスト店", true, 25, 25, 5L);
    }

    // ---------------------------------------------------------------- No.7・8 割増率（第1.2版）

    @Test
    void No7_割増率が空_E2903とE2905で再表示し保存しない() throws Exception {
        MvcResult result = mvc.perform(post("/manager/settings").param("storeName", "テスト店")
                .param("overtimePremiumPercent", "").param("nightPremiumPercent", ""))
                .andReturn();

        assertThat(codes(result, "overtimePremiumPercent")).containsExactly("NotNull");
        assertThat(codes(result, "nightPremiumPercent")).containsExactly("NotNull");
        assertNotSaved(result);
    }

    @ParameterizedTest(name = "No.8 割増率 {0} は {1}")
    @CsvSource({ "24, Min", "101, Max" })
    void No8_割増率が24と101_E2904とE2906で再表示し保存しない(String value, String code) throws Exception {
        MvcResult result = mvc.perform(post("/manager/settings").param("storeName", "テスト店")
                .param("overtimePremiumPercent", value).param("nightPremiumPercent", value))
                .andReturn();

        assertThat(codes(result, "overtimePremiumPercent")).containsExactly(code);
        assertThat(codes(result, "nightPremiumPercent")).containsExactly(code);
        assertNotSaved(result);
    }

    @ParameterizedTest(name = "No.8・9 残業 {0}・深夜 {1} は保存できる")
    @CsvSource({ "25, 100", "100, 25", "30, 25" })
    void No8_割増率が25と100と30_その値で保存する(int overtime, int night) throws Exception {
        mvc.perform(post("/manager/settings").param("storeName", "テスト店").param("showOthersShifts", "true")
                .param("overtimePremiumPercent", String.valueOf(overtime))
                .param("nightPremiumPercent", String.valueOf(night)))
                .andExpect(redirectedUrl("/manager/settings"))
                .andExpect(flash().attribute("successMessage", "I2901"));

        verify(storeSettingService).update("テスト店", true, overtime, night, 5L);
    }

    @Test
    void 割増率が数字でない_型の変換エラーで再表示し保存しない() throws Exception {
        MvcResult result = mvc.perform(post("/manager/settings").param("storeName", "テスト店")
                .param("overtimePremiumPercent", "abc").param("nightPremiumPercent", "25"))
                .andReturn();

        assertThat(codes(result, "overtimePremiumPercent")).containsExactly("typeMismatch");
        assertNotSaved(result);
    }
}
