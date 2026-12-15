package jp.numajo.fgroup.shift.controller.staff;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import java.time.LocalDate;
import java.time.YearMonth;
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
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.BindingResult;

import jp.numajo.fgroup.shift.constant.Role;
import jp.numajo.fgroup.shift.dto.WagePageView;
import jp.numajo.fgroup.shift.entity.User;
import jp.numajo.fgroup.shift.form.MonthlyGoalForm;
import jp.numajo.fgroup.shift.security.LoginUser;
import jp.numajo.fgroup.shift.service.WageService;

/**
 * StaffWageController（SB-07）の単体テスト（20-SB-07 3.1・3.2、7章 No.13・14、97_テスト計画書 4.2）。
 *
 * <p>
 * WageService はモックにし（既定の支払月は 2026-12）、MockMvc（standalone）で支払月の決め方・入力チェック・
 * フラッシュ・リダイレクト先を確かめる。画面の描画・DB・権限は StaffWageFlowTests で確かめる。
 * </p>
 *
 * <pre>
 * toPayMonth の判定                       | 真                         | 偽
 * payMonth == null                        | 支払月がない_既定           | ほか
 * YearMonth.parse が失敗する               | 形式違い（abc・2026-13）_既定 | ほか
 * isViewable（範囲の中）                   | 12か月前・1か月後_そのまま    | 13か月前・2か月後_既定
 *
 * saveGoal の判定                          | 真                         | 偽
 * bindingResult.hasErrors()               | 0・10000000・数字でない      | 1・9999999・空
 * form.getMonthlyGoal() != null           | I1703（1・9999999）         | I1704（空）
 * （条件）@Min(1) 違反／@Max(9999999) 違反 は片方ずつしか起きない（0 は Min だけ、10000000 は Max だけ）
 * </pre>
 */
class StaffWageControllerTests {

    private static final String FORM = "monthlyGoalForm";
    private static final YearMonth DEFAULT = YearMonth.of(2026, 12);

    private WageService wageService;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        wageService = mock(WageService.class);
        when(wageService.defaultPayMonth()).thenReturn(DEFAULT);
        when(wageService.getPage(anyLong(), any())).thenAnswer(inv -> page(inv.getArgument(1), 50000));
        mvc = MockMvcBuilders.standaloneSetup(new StaffWageController(wageService))
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .build();
        User u = new User();
        u.setId(7L);
        u.setLoginId("staff1");
        u.setRole(Role.STAFF);
        u.setActive(true);
        LoginUser loginUser = new LoginUser(u, false);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(loginUser, null, loginUser.getAuthorities()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    /** 中身は確かめないので、支払月と目標だけ入れた画面の値。 */
    private static WagePageView page(YearMonth payMonth, Integer goal) {
        return new WagePageView(payMonth, payMonth.atDay(25), "", LocalDate.MIN, LocalDate.MIN, "", null, null, goal,
                "", 0, "", 0, "", 0, 0, "", 0, "", 0, "", 0, "", List.of(), 0, false);
    }

    private static List<String> codes(MvcResult result) {
        BindingResult binding = (BindingResult) result.getModelAndView().getModel()
                .get(BindingResult.MODEL_KEY_PREFIX + FORM);
        return binding.getFieldErrors("monthlyGoal").stream().map(e -> e.getCode()).toList();
    }

    // ---------------------------------------------------------------- 3.1 初期表示・No.14

    @Test
    void 支払月がない_既定の支払月で表示し_フォームに今の目標と支払月を入れる() throws Exception {
        MvcResult result = mvc.perform(get("/staff/wages"))
                .andExpect(status().isOk())
                .andExpect(view().name("staff/wages"))
                .andReturn();

        verify(wageService).getPage(7L, DEFAULT);
        MonthlyGoalForm form = (MonthlyGoalForm) result.getModelAndView().getModel().get(FORM);
        assertThat(form.getMonthlyGoal()).isEqualTo(50000);
        assertThat(form.getPayMonth()).isEqualTo("2026-12");
        assertThat(result.getModelAndView().getModel().get("page")).isInstanceOf(WagePageView.class);
    }

    @ParameterizedTest(name = "payMonth「{0}」は {1}")
    @CsvSource({
            "'', 2026-12",
            "abc, 2026-12",
            "2026-13, 2026-12",
            "2025-11, 2026-12",
            "2025-12, 2025-12",
            "2026-11, 2026-11",
            "2027-01, 2027-01",
            "2027-02, 2026-12" })
    void 支払月_形式違いや範囲の外は既定の支払月(String payMonth, String expected) throws Exception {
        mvc.perform(get("/staff/wages").param("payMonth", payMonth)).andExpect(status().isOk());

        verify(wageService).getPage(7L, YearMonth.parse(expected));
    }

    // ---------------------------------------------------------------- 3.2 月間目標の保存・No.13

    @ParameterizedTest(name = "月間目標 {0} は保存して I1703")
    @CsvSource({ "1", "9999999" })
    void 月間目標が1と9999999_保存してI1703で同じ支払月へ戻る(int goal) throws Exception {
        mvc.perform(post("/staff/wages/goal").param("monthlyGoal", String.valueOf(goal)).param("payMonth", "2026-11"))
                .andExpect(redirectedUrl("/staff/wages?payMonth=2026-11"))
                .andExpect(flash().attribute("successMessage", "I1703"));

        verify(wageService).saveGoal(7L, goal);
    }

    @Test
    void 月間目標が空_目標を消してI1704() throws Exception {
        mvc.perform(post("/staff/wages/goal").param("monthlyGoal", "").param("payMonth", "2026-12"))
                .andExpect(redirectedUrl("/staff/wages?payMonth=2026-12"))
                .andExpect(flash().attribute("successMessage", "I1704"));

        verify(wageService).saveGoal(7L, null);
    }

    @ParameterizedTest(name = "月間目標 {0} は {1}")
    @CsvSource({ "0, Min", "10000000, Max", "abc, typeMismatch" })
    void 月間目標が0と10000000と数字でない_エラーで再表示し保存しない(String goal, String code) throws Exception {
        MvcResult result = mvc.perform(post("/staff/wages/goal").param("monthlyGoal", goal)
                .param("payMonth", "2026-11"))
                .andExpect(status().isOk())
                .andExpect(view().name("staff/wages"))
                .andReturn();

        assertThat(codes(result)).containsExactly(code);
        verify(wageService).getPage(7L, YearMonth.of(2026, 11));
        verify(wageService, never()).saveGoal(any(), any());
    }

    @Test
    void 戻り先の支払月が形式違い_送られた文字ではなく既定の支払月へ戻る() throws Exception {
        mvc.perform(post("/staff/wages/goal").param("monthlyGoal", "1000").param("payMonth", "x\r\nSet-Cookie:a"))
                .andExpect(redirectedUrl("/staff/wages?payMonth=2026-12"));
    }
}
