package jp.numajo.fgroup.shift.controller.manager;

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
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.TestConstructor.AutowireMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import jp.numajo.fgroup.shift.constant.Role;
import jp.numajo.fgroup.shift.entity.User;
import jp.numajo.fgroup.shift.repository.UserRepository;
import jp.numajo.fgroup.shift.security.LoginUser;
import lombok.RequiredArgsConstructor;

/**
 * 時給設定の流れの結合テスト（20-SM-03-1 7章 No.3〜11、20-SM-03 6章 No.13、97_テスト計画書 4.2）。
 *
 * <p>
 * shift_test の DB と本物の SecurityConfig・StaffWageService・StaffWageRepository を使い、画面（HTML）も描画する。
 * {@code @Transactional} は付けず、ログインID が「fwg」で始まるユーザーと、その時給・操作ログを各テストの前後で消す。
 * 7章 No.12（SB-07 で計算される）は SB-07 の PR で確かめる。
 * </p>
 */
@SpringBootTest
@ActiveProfiles("test")
@RequiredArgsConstructor
@TestConstructor(autowireMode = AutowireMode.ALL)
class StaffWageFlowTests {

    private final WebApplicationContext context;
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JdbcTemplate jdbcTemplate;

    private MockMvc mvc;
    private LoginUser manager;
    private Long managerId;
    private Long staffId;
    private Long otherStaffId;
    private String base;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        cleanUp();
        User mgr = saveUser("fwgmgr", Role.MANAGER);
        managerId = mgr.getId();
        manager = new LoginUser(mgr, false);
        staffId = saveUser("fwgstaff", Role.STAFF).getId();
        otherStaffId = saveUser("fwgother", Role.STAFF).getId();
        base = "/manager/staff/" + staffId + "/wages";
    }

    @AfterEach
    void tearDown() {
        cleanUp();
    }

    private User saveUser(String loginId, Role role) {
        User u = new User();
        u.setLoginId(loginId);
        u.setPasswordHash(passwordEncoder.encode("Passw0rd!Passw0rd!"));
        u.setName("時給" + loginId);
        u.setRole(role);
        u.setActive(true);
        u.setMustChangePassword(false);
        return userRepository.save(u);
    }

    private void cleanUp() {
        jdbcTemplate.update("DELETE FROM staff_wages WHERE user_id IN "
                + "(SELECT id FROM users WHERE login_id LIKE 'fwg%')");
        jdbcTemplate.update("DELETE FROM operation_logs "
                + "WHERE user_id IN (SELECT id FROM users WHERE login_id LIKE 'fwg%')");
        jdbcTemplate.update("DELETE FROM users WHERE login_id LIKE 'fwg%'");
    }

    private MockHttpServletRequestBuilder postAs(String url) {
        return post(url).with(csrf()).with(user(manager));
    }

    private Long insertWage(Long userId, String start, String end, int wage) {
        jdbcTemplate.update("INSERT INTO staff_wages (user_id, start_date, end_date, hourly_wage) VALUES (?, ?, ?, ?)",
                userId, start, end, wage);
        return jdbcTemplate.queryForObject("SELECT MAX(id) FROM staff_wages WHERE user_id = ?", Long.class, userId);
    }

    private long wageCount() {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM staff_wages WHERE user_id = ?", Long.class, staffId);
    }

    private List<Map<String, Object>> logs() {
        return jdbcTemplate.queryForList("SELECT action, target, detail FROM operation_logs WHERE user_id = ? "
                + "AND action = 'STAFF_WAGE_UPDATE' ORDER BY id", managerId);
    }

    /** 追加を送り、成功なら I2206 でリダイレクト、失敗なら 200 の画面（HTML）を返す。 */
    private String add(String start, String end, String wage) throws Exception {
        return mvc.perform(postAs(base).param("startDate", start).param("endDate", end).param("hourlyWage", wage))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private void addOk(String start, String end, String wage) throws Exception {
        mvc.perform(postAs(base).param("startDate", start).param("endDate", end).param("hourlyWage", wage))
                .andExpect(redirectedUrl(base))
                .andExpect(flash().attribute("successMessage", "I2206"));
    }

    // ---------------------------------------------------------------- 表示

    @Test
    void 時給がない状態で開く_見出しと説明とI2209が出て追加の形になる() throws Exception {
        String html = mvc.perform(get(base).with(user(manager)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(html).contains("時給fwgstaffさんの時給", "時給が変わるときは", "時給が登録されていません。",
                "時給を追加", "時給が変わるときに入れます");
        assertThat(html).doesNotContain("やめる");
    }

    @Test
    void 時給がある状態で編集を開く_新しい順の表と編集中の行の色と変更の形になる() throws Exception {
        insertWage(staffId, "2026-04-01", "2026-09-30", 1050);
        Long newer = insertWage(staffId, "2026-10-01", null, 1100);

        String html = mvc.perform(get(base).param("editId", String.valueOf(newer)).with(user(manager)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(html.indexOf("2026年10月1日")).isLessThan(html.indexOf("2026年4月1日"));
        assertThat(html).contains("2026年9月30日", "（なし）", "1,050円", "1,100円", "table-success",
                "時給を変更", "やめる", "value=\"2026-10-01\"", "value=\"1100\"", "table-responsive",
                "この時給を削除します。よろしいですか？");
    }

    @Test
    void SM03の編集画面_時給設定ボタンが出る() throws Exception {
        String html = mvc.perform(get("/manager/staff/" + staffId).with(user(manager)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(html).contains("href=\"/manager/staff/" + staffId + "/wages\"", "時給設定");
    }

    @Test
    void SM03の登録画面_時給設定ボタンは出ない() throws Exception {
        String html = mvc.perform(get("/manager/staff/new").with(user(manager)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(html).doesNotContain("/wages\"", ">時給設定</a>");
    }

    // ---------------------------------------------------------------- 追加（7章 No.3〜6）

    @Test
    void No3_終了日が開始日の前日_E2213で入れた値が残り増えない() throws Exception {
        String html = add("2026-04-01", "2026-03-31", "1100");

        assertThat(html).contains("適用終了日は、適用開始日と同じ日かそれより後の日付にしてください。",
                "value=\"2026-04-01\"", "value=\"2026-03-31\"", "value=\"1100\"");
        assertThat(wageCount()).isZero();
    }

    @Test
    void No3_終了日が開始日と同じ日と空_どちらも保存できる() throws Exception {
        addOk("2026-04-01", "2026-04-01", "1100");
        addOk("2026-04-02", "", "1100");

        assertThat(wageCount()).isEqualTo(2);
    }

    @Test
    void No4_終わりのない行のあとに10月1日からを追加_E2214でなしと出て入れた値が残る() throws Exception {
        insertWage(staffId, "2026-04-01", null, 1050);

        String html = add("2026-10-01", "", "1100");

        assertThat(html).contains("2026年4月1日〜（なし）の時給と期間が重なっています。", "value=\"2026-10-01\"",
                "value=\"1100\"");
        assertThat(wageCount()).isEqualTo(1);
    }

    @Test
    void No5_9月30日までの行のあとに9月30日から_E2214_10月1日からは保存できる() throws Exception {
        insertWage(staffId, "2026-04-01", "2026-09-30", 1050);

        assertThat(add("2026-09-30", "", "1100")).contains("2026年4月1日〜2026年9月30日の時給と期間が重なっています。");
        addOk("2026-10-01", "", "1100");

        assertThat(wageCount()).isEqualTo(2);
    }

    @Test
    void No6_4月1日からの行の前に3月1日から3月31日は保存でき_4月1日までは重なる() throws Exception {
        insertWage(staffId, "2026-04-01", "2026-09-30", 1050);

        addOk("2026-03-01", "2026-03-31", "1000");
        jdbcTemplate.update("DELETE FROM staff_wages WHERE user_id = ? AND start_date = '2026-03-01'", staffId);
        assertThat(add("2026-03-01", "2026-04-01", "1000")).contains("の時給と期間が重なっています。");

        assertThat(wageCount()).isEqualTo(1);
    }

    @Test
    void ほかの人の時給とは重ならない扱い_同じ期間でも保存できる() throws Exception {
        insertWage(otherStaffId, "2026-04-01", null, 1050);

        addOk("2026-04-01", "", "1100");

        assertThat(wageCount()).isEqualTo(1);
    }

    // ---------------------------------------------------------------- 変更（7章 No.7・8）

    @Test
    void No7_変更で自分の行の期間だけを動かす_自分とは重ならない扱いで保存できる() throws Exception {
        Long id = insertWage(staffId, "2026-04-01", null, 1100);

        mvc.perform(postAs(base + "/" + id).param("startDate", "2026-05-01").param("endDate", "2027-03-31")
                .param("hourlyWage", "1100"))
                .andExpect(redirectedUrl(base))
                .andExpect(flash().attribute("successMessage", "I2207"));

        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT start_date, end_date FROM staff_wages WHERE id = ?", id);
        assertThat(row.get("start_date").toString()).isEqualTo("2026-05-01");
        assertThat(row.get("end_date").toString()).isEqualTo("2027-03-31");
        assertThat(logs()).singleElement().satisfies(log -> {
            assertThat(log.get("target")).isEqualTo("user:" + staffId);
            assertThat(log.get("detail")).isEqualTo("update 2026-04-01〜 1100 → 2026-05-01〜2027-03-31 1100");
        });
    }

    @Test
    void 変更でほかの行と重なる_E2214で変更の形のまま再表示する() throws Exception {
        insertWage(staffId, "2026-04-01", "2026-09-30", 1050);
        Long id = insertWage(staffId, "2026-10-01", null, 1100);

        String html = mvc.perform(postAs(base + "/" + id).param("startDate", "2026-09-30").param("hourlyWage", "1100"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(html).contains("2026年4月1日〜2026年9月30日の時給と期間が重なっています。", "時給を変更",
                "value=\"2026-09-30\"");
        assertThat(logs()).isEmpty();
    }

    @Test
    void No8_何も変えずに変更_操作ログは増えずI2207は出る() throws Exception {
        Long id = insertWage(staffId, "2026-04-01", null, 1100);

        mvc.perform(postAs(base + "/" + id).param("startDate", "2026-04-01").param("endDate", "")
                .param("hourlyWage", "1100"))
                .andExpect(flash().attribute("successMessage", "I2207"));

        assertThat(logs()).isEmpty();
    }

    // ---------------------------------------------------------------- 削除（7章 No.9）

    @Test
    void No9_削除_行が消え操作ログが1件() throws Exception {
        Long id = insertWage(staffId, "2026-04-01", null, 1100);

        mvc.perform(postAs(base + "/" + id + "/delete"))
                .andExpect(redirectedUrl(base))
                .andExpect(flash().attribute("successMessage", "I2208"));

        assertThat(wageCount()).isZero();
        assertThat(logs()).singleElement().satisfies(log -> {
            assertThat(log.get("target")).isEqualTo("user:" + staffId);
            assertThat(log.get("detail")).isEqualTo("delete 2026-04-01〜 1100");
        });
    }

    // ---------------------------------------------------------------- 404（7章 No.10）

    @Test
    void No10_店長と管理者のid_開くと追加が404() throws Exception {
        Long adminId = saveUser("fwgadmin", Role.ADMIN).getId();
        for (Long id : List.of(managerId, adminId)) {
            mvc.perform(get("/manager/staff/" + id + "/wages").with(user(manager)))
                    .andExpect(status().isNotFound());
            mvc.perform(postAs("/manager/staff/" + id + "/wages").param("startDate", "2026-04-01")
                    .param("hourlyWage", "1100"))
                    .andExpect(status().isNotFound());
        }
        mvc.perform(get("/manager/staff/999999999/wages").with(user(manager)))
                .andExpect(status().isNotFound());
    }

    @Test
    void No10_ほかの人のwageIdとないwageId_編集表示と変更と削除が404() throws Exception {
        Long others = insertWage(otherStaffId, "2026-04-01", null, 1050);
        for (Long wageId : List.of(others, 999999999L)) {
            mvc.perform(get(base).param("editId", String.valueOf(wageId)).with(user(manager)))
                    .andExpect(status().isNotFound());
            mvc.perform(postAs(base + "/" + wageId).param("startDate", "2026-04-01").param("hourlyWage", "1100"))
                    .andExpect(status().isNotFound());
            mvc.perform(postAs(base + "/" + wageId + "/delete"))
                    .andExpect(status().isNotFound());
        }
        Long count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM staff_wages WHERE id = ?", Long.class, others);
        assertThat(count).isEqualTo(1);
    }

    // ---------------------------------------------------------------- 操作ログ（7章 No.11）・権限

    @Test
    void No11_追加の操作ログ_STAFF_WAGE_UPDATEでtargetとdetailの形() throws Exception {
        addOk("2026-04-01", "2027-03-31", "1100");
        addOk("2027-04-01", "", "1200");

        assertThat(logs()).extracting(l -> l.get("detail"))
                .containsExactly("add 2026-04-01〜2027-03-31 1100", "add 2027-04-01〜 1200");
        assertThat(logs()).allSatisfy(l -> assertThat(l.get("target")).isEqualTo("user:" + staffId));
    }

    @Test
    void バイトでログインして開く_自分のホームへ戻される() throws Exception {
        User staff = userRepository.findById(staffId).orElseThrow();
        mvc.perform(get(base).with(user(new LoginUser(staff, false))))
                .andExpect(redirectedUrl("/staff/home"));
    }

    @Test
    void CSRFトークンなしで追加_店長のホームへ戻り増えない() throws Exception {
        MockHttpSession session = new MockHttpSession();
        // セッションにトークンがないと /login?expired へ行くので、先に画面を開いてトークンを作っておく
        mvc.perform(get(base).with(user(manager)).session(session)).andExpect(status().isOk());

        mvc.perform(post(base).with(user(manager)).session(session).param("startDate", "2026-04-01")
                .param("hourlyWage", "1100"))
                .andExpect(redirectedUrl("/manager/home"));

        assertThat(wageCount()).isZero();
        assertThat(logs()).isEmpty();
    }
}
