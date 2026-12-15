package jp.numajo.fgroup.shift.controller.staff;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.YearMonth;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.TestConstructor.AutowireMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import jp.numajo.fgroup.shift.constant.Role;
import jp.numajo.fgroup.shift.entity.User;
import jp.numajo.fgroup.shift.repository.UserRepository;
import jp.numajo.fgroup.shift.security.LoginUser;
import jp.numajo.fgroup.shift.service.WageService;
import lombok.RequiredArgsConstructor;

/**
 * SB-07 給料の結合テスト（20-SB-07 2章・3章、7章 No.8・12・13・17・19、97_テスト計画書 4.2）。
 *
 * <p>
 * shift_test の DB と本物の SecurityConfig・WageService・テンプレート（staff/wages.html・layout/base.html）を使う。
 * テストごとにロールバックする。今の日時は本物の Clock なので、締め期間は既定の支払月（今日から決まる）にし、
 * その締め期間の2つの募集期間は、BT-01 が作っていればそれを公開済みにし、なければ作る。
 * 計算の細かい決まりは WageServiceStaticTests・WageServiceTests（Clock を固定）で確かめる。
 * </p>
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
@RequiredArgsConstructor
@TestConstructor(autowireMode = AutowireMode.ALL)
class StaffWageFlowTests {

    private final WebApplicationContext context;
    private final UserRepository userRepository;
    private final WageService wageService;
    private final JdbcTemplate jdbcTemplate;

    private MockMvc mvc;
    private LoginUser staff;
    private Long staffId;
    private YearMonth payMonth;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        User u = saveUser("fwstaff", Role.STAFF);
        staffId = u.getId();
        staff = new LoginUser(u, false);
        payMonth = wageService.defaultPayMonth();
    }

    // ---------------------------------------------------------------- 準備

    private User saveUser(String loginId, Role role) {
        User u = new User();
        u.setLoginId(loginId);
        u.setPasswordHash("x");
        u.setName("テスト" + loginId);
        u.setRole(role);
        u.setActive(true);
        u.setMustChangePassword(false);
        return userRepository.save(u);
    }

    /** 募集期間を status にする。なければ作る。期間のIDを返す。 */
    private Long period(LocalDate start, LocalDate end, String status) {
        Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM shift_periods WHERE start_date = ?",
                Integer.class, start);
        if (count == 0) {
            jdbcTemplate.update("INSERT INTO shift_periods (start_date, end_date, deadline_at, status) "
                    + "VALUES (?, ?, ?, ?)", start, end, start.minusDays(10).atTime(23, 59), status);
        } else {
            jdbcTemplate.update("UPDATE shift_periods SET status = ? WHERE start_date = ?", status, start);
        }
        return jdbcTemplate.queryForObject("SELECT id FROM shift_periods WHERE start_date = ?", Long.class, start);
    }

    /** 締め期間（前月16日〜当月15日）の前半の募集期間（前月16日〜末日）。 */
    private Long firstPeriod(String status) {
        YearMonth prev = payMonth.minusMonths(1);
        return period(prev.atDay(16), prev.atEndOfMonth(), status);
    }

    /** 締め期間の後半の募集期間（当月1日〜15日）。 */
    private Long secondPeriod(String status) {
        return period(payMonth.atDay(1), payMonth.atDay(15), status);
    }

    private String body(String url) throws Exception {
        return mvc.perform(get(url).with(user(staff)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    // ---------------------------------------------------------------- 表示

    @Test
    void シフトがある_円グラフと内訳と合計が出て_メニューの給料がactive() throws Exception {
        Long first = firstPeriod("PUBLISHED");
        secondPeriod("PUBLISHED");
        jdbcTemplate.update("INSERT INTO shift_assignments (period_id, user_id, work_date, slot_id, start_time, "
                + "end_time, status) VALUES (?, ?, ?, 1, '08:00', '17:00', 'ASSIGNED')", first, staffId,
                payMonth.minusMonths(1).atDay(16));
        jdbcTemplate.update("INSERT INTO staff_wages (user_id, start_date, end_date, hourly_wage) "
                + "VALUES (?, '2000-01-01', NULL, 1100)", staffId);

        String html = body("/staff/wages");

        assertThat(html).contains(payMonth.getYear() + "年" + payMonth.getMonthValue() + "月25日払い")
                .contains("class=\"wage-ring\"")
                .containsPattern("aria-label=\"今日までの給料 [0-9,]+円、給料見込 8,800円\"")
                .contains("stroke-dasharray=\"100 100\"")
                .contains("☀日勤").contains("8時間00分").contains("1,100円").contains("8,800円")
                .contains("合計")
                .contains("月間目標 <span class=\"fw-bold\">未設定</span>")
                .containsPattern("class=\"active\"[^>]*>💴 給料|💴 給料")
                .doesNotContain("時給が設定されていない日が")
                .doesNotContain("まだ公開されていないシフトがあります。");
        assertThat(html).containsPattern("href=\"/staff/wages\"[^>]*class=\"active\"");
    }

    @Test
    void 時給がない日と公開前の期間がある_W1701とI1702が出て時給は未設定() throws Exception {
        Long first = firstPeriod("PUBLISHED");
        secondPeriod("CLOSED");
        jdbcTemplate.update("INSERT INTO shift_assignments (period_id, user_id, work_date, slot_id, start_time, "
                + "end_time, status) VALUES (?, ?, ?, 2, '17:00', '22:00', 'ASSIGNED')", first, staffId,
                payMonth.minusMonths(1).atDay(16));

        String html = body("/staff/wages");

        assertThat(html).contains("時給が設定されていない日が1日あります。その日は0円で計算しています。店長に確認してください。")
                .contains("まだ公開されていないシフトがあります。")
                .contains("未設定")
                .contains("☾夕勤");
    }

    @Test
    void シフトがない_I1701が出て表は出ない() throws Exception {
        String html = body("/staff/wages");

        assertThat(html).contains("この締め期間に確定したシフトはありません。")
                .doesNotContain("class=\"table table-sm align-middle wage-table\"")
                .contains("stroke-dasharray=\"0 100\"")
                .contains("税金・保険料・交通費は入っていません。");
    }

    @Test
    void 範囲の外の支払月_既定の支払月で表示する() throws Exception {
        String html = body("/staff/wages?payMonth=" + payMonth.plusMonths(2));

        assertThat(html).contains(payMonth.getYear() + "年" + payMonth.getMonthValue() + "月25日払い");
    }

    // ---------------------------------------------------------------- 月間目標（No.13）

    @Test
    void 月間目標を保存する_DBに入りI1703が出る_空で保存すると消えてI1704() throws Exception {
        mvc.perform(post("/staff/wages/goal").with(csrf()).with(user(staff))
                .param("monthlyGoal", "50000").param("payMonth", payMonth.toString()))
                .andExpect(redirectedUrl("/staff/wages?payMonth=" + payMonth))
                .andExpect(flash().attribute("successMessage", "I1703"));
        // 同じトランザクションの中なので、JDBC で読む前に JPA の変更を DB へ出す
        userRepository.flush();
        assertThat(jdbcTemplate.queryForObject("SELECT monthly_goal FROM users WHERE id = ?", Integer.class,
                staffId)).isEqualTo(50000);

        mvc.perform(post("/staff/wages/goal").with(csrf()).with(user(staff))
                .param("monthlyGoal", "").param("payMonth", payMonth.toString()))
                .andExpect(flash().attribute("successMessage", "I1704"));
        userRepository.flush();
        assertThat(jdbcTemplate.queryForObject("SELECT monthly_goal FROM users WHERE id = ?", Integer.class,
                staffId)).isNull();
    }

    @Test
    void 月間目標が0_E1701が画面に出て保存しない() throws Exception {
        String html = mvc.perform(post("/staff/wages/goal").with(csrf()).with(user(staff))
                .param("monthlyGoal", "0").param("payMonth", payMonth.toString()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        userRepository.flush();

        assertThat(html).contains("月間目標は1〜9999999の数字で入力してください。")
                .containsPattern("name=\"monthlyGoal\"[^>]*value=\"0\"|value=\"0\"[^>]*name=\"monthlyGoal\"");
        assertThat(jdbcTemplate.queryForObject("SELECT monthly_goal FROM users WHERE id = ?", Integer.class,
                staffId)).isNull();
    }

    @Test
    void CSRFトークンなしで保存する_保存しない() throws Exception {
        mvc.perform(post("/staff/wages/goal").with(user(staff)).param("monthlyGoal", "50000"));
        userRepository.flush();

        assertThat(jdbcTemplate.queryForObject("SELECT monthly_goal FROM users WHERE id = ?", Integer.class,
                staffId)).isNull();
    }

    // ---------------------------------------------------------------- 権限（No.17）

    @Test
    void 店長と管理者が開く_自分のホームへ戻される() throws Exception {
        LoginUser manager = new LoginUser(saveUser("fwmanager", Role.MANAGER), false);
        LoginUser admin = new LoginUser(saveUser("fwadmin", Role.ADMIN), false);

        mvc.perform(get("/staff/wages").with(user(manager))).andExpect(redirectedUrl("/manager/home"));
        mvc.perform(get("/staff/wages").with(user(admin))).andExpect(redirectedUrl("/admin/home"));
    }
}
