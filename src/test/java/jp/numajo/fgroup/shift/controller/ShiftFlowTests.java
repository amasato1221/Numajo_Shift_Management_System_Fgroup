package jp.numajo.fgroup.shift.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.TestConstructor.AutowireMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import jakarta.persistence.EntityManager;
import jp.numajo.fgroup.shift.constant.BadgeType;
import jp.numajo.fgroup.shift.constant.Role;
import jp.numajo.fgroup.shift.constant.WarningType;
import jp.numajo.fgroup.shift.dto.CalendarDay;
import jp.numajo.fgroup.shift.dto.PeriodCalendar;
import jp.numajo.fgroup.shift.dto.PeriodPageView;
import jp.numajo.fgroup.shift.dto.RequestPageView;
import jp.numajo.fgroup.shift.dto.ShiftBadge;
import jp.numajo.fgroup.shift.dto.ShiftWarning;
import jp.numajo.fgroup.shift.entity.Skill;
import jp.numajo.fgroup.shift.entity.User;
import jp.numajo.fgroup.shift.repository.SkillRepository;
import jp.numajo.fgroup.shift.repository.UserRepository;
import jp.numajo.fgroup.shift.security.LoginUser;
import jp.numajo.fgroup.shift.service.PeriodService;
import jp.numajo.fgroup.shift.util.DateTimeUtil;
import lombok.RequiredArgsConstructor;

/**
 * 画面をまたぐ流れの結合テスト（97_テスト計画書 4.2）。
 *
 * <p>
 * (1) バイトが希望を出す（SB-03）→ (2) BT-02 で締める → (3) 店長が割り当てて公開（SM-06）→
 * (4) バイトにお知らせ（PUBLISHED）が届き、SB-02 に出る → (5) 欠勤登録（SM-07）→
 * (6) 欠員通知（VACANCY）が条件に合う人だけに届く、を shift_test の DB と本物の SecurityConfig・Service・
 * テンプレートで通す。テストごとにロールバックする。JPA の変更を JdbcTemplate で確かめる前に flush する。
 * </p>
 * <p>
 * 今の日時は 2098/2/10 9:00 に固定する（97 3.1。SB-02 の期間の選択肢と、SM-07 の「今日以降」に入れるため）。
 * BT-02 の PeriodScheduler は test のプロファイルでは動かない（{@code @Profile("!test")}）ので、BT-02 が呼ぶ
 * {@link PeriodService#closeExpiredPeriods(LocalDateTime)} を、締切の翌日 0:00:30 の日時で呼ぶ（95 3章）。
 * テスト同士は順番に頼らず、それぞれが (1) から必要なところまでを自分で行う。
 * 分岐の細かい組み合わせは、各画面の 〜ControllerTests・〜FlowTests・〜ServiceTests で確かめる。
 * </p>
 *
 * <pre>
 * データ（期間 2098/3/1〜3/15、期限 2/15 23:59:59、受付中。日勤の必要職能はレジ。
 *         必要人数は 3/5 の日勤だけ2人、ほかは0人。日付 D＝3/5）
 * 人   | 職能 | 状態          | 希望（D の日勤） | 割当（D）
 * A    | レジ | 有効          | ○               | 日勤 → 欠勤にする
 * B    | レジ | 有効          | ○               | 日勤
 * C    | レジ | 有効          | 未提出           | なし
 * G    | レジ | 有効・研修中   | 未提出           | なし
 * E    | なし | 有効          | 未提出           | なし
 * F    | レジ | 無効          | 未提出           | なし
 * 店長 | なし | 有効          | －               | －
 *
 * 欠員通知の相手（20-SM-07 3.4。A の D の日勤を欠勤にしたとき）
 * 人   | 本人 | 重なる割当 | 職能（レジ） | 有効 | バイト | 結果
 * A    | 真   | －         | 真           | 真   | 真     | 届かない（本人には CHANGED）
 * B    | 偽   | 真         | 真           | 真   | 真     | 届かない
 * C    | 偽   | 偽         | 真           | 真   | 真     | 届く
 * G    | 偽   | 偽         | 真           | 真   | 真     | 届く（研修中も入る）
 * E    | 偽   | 偽         | 偽           | 真   | 真     | 届かない
 * F    | 偽   | 偽         | 真           | 偽   | 真     | 届かない
 * 店長 | 偽   | 偽         | 偽           | 真   | 偽     | 届かない
 * </pre>
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
@RequiredArgsConstructor
@TestConstructor(autowireMode = AutowireMode.ALL)
class ShiftFlowTests {

    private static final LocalDate START = LocalDate.of(2098, 3, 1);
    private static final LocalDate END = LocalDate.of(2098, 3, 15);
    private static final LocalDate DAY = LocalDate.of(2098, 3, 5);
    private static final LocalDateTime DEADLINE = PeriodService.deadlineOf(START);
    private static final LocalDateTime BT02_RUN = DEADLINE.toLocalDate().plusDays(1).atTime(0, 0, 30);
    private static final String NOTICE = "入れる方は店舗に連絡してください（テスト）";
    private static final byte DAY_SLOT = 1;

    private final WebApplicationContext context;
    private final UserRepository userRepository;
    private final SkillRepository skillRepository;
    private final PeriodService periodService;
    private final JdbcTemplate jdbcTemplate;
    private final EntityManager entityManager;

    private MockMvc mvc;
    private long periodId;
    private User manager;
    private User staffA;
    private User staffB;
    private User staffC;

    /** 今の日時を 2098/2/10 9:00（日本時間）に固定する（97 3.1）。 */
    @TestConfiguration
    static class FixedClockConfig {

        @Bean
        @Primary
        Clock fixedClock() {
            return Clock.fixed(Instant.parse("2098-02-10T00:00:00Z"), ZoneId.of("Asia/Tokyo"));
        }
    }

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        // ロールバックするので、枠の必要職能・必要人数はこのテストの値に入れ替えてよい
        jdbcTemplate.update("DELETE FROM slot_required_skills");
        jdbcTemplate.update("UPDATE required_staff_defaults SET required_count = 0");
        jdbcTemplate.update("DELETE FROM required_staff_overrides WHERE work_date BETWEEN ? AND ?", START, END);
        jdbcTemplate.update("INSERT INTO required_staff_overrides (work_date, slot_id, required_count) "
                + "VALUES (?, ?, 2)", DAY, DAY_SLOT);

        Skill register = skillRepository.save(skill("fzレジ"));
        jdbcTemplate.update("INSERT INTO slot_required_skills (slot_id, skill_id) VALUES (?, ?)", DAY_SLOT,
                register.getId());

        manager = save("fzmgr", "店長テスト", "てんちょう", Role.MANAGER, true, false);
        staffA = save("fza", "欠勤する人テスト", "あ", Role.STAFF, true, false, register);
        staffB = save("fzb", "同じ日勤の人テスト", "い", Role.STAFF, true, false, register);
        staffC = save("fzc", "相手Cテスト", "う", Role.STAFF, true, false, register);
        save("fzg", "研修中の人テスト", "え", Role.STAFF, true, true, register);
        save("fze", "職能なしテスト", "お", Role.STAFF, true, false);
        save("fzf", "無効な人テスト", "か", Role.STAFF, false, false, register);

        jdbcTemplate.update("DELETE FROM shift_periods WHERE start_date = ?", START);
        jdbcTemplate.update("INSERT INTO shift_periods (start_date, end_date, deadline_at, status) "
                + "VALUES (?, ?, ?, 'OPEN')", START, END, DEADLINE);
        periodId = jdbcTemplate.queryForObject("SELECT id FROM shift_periods WHERE start_date = ?", Long.class,
                START);
    }

    // ---------------------------------------------------------------- 準備

    private static Skill skill(String name) {
        Skill skill = new Skill();
        skill.setName(name);
        return skill;
    }

    private User save(String loginId, String name, String kana, Role role, boolean active, boolean trainee,
            Skill... skills) {
        User user = new User();
        user.setLoginId(loginId);
        user.setPasswordHash("dummy");
        user.setName(name);
        user.setNameKana(kana);
        user.setRole(role);
        user.setActive(active);
        user.setTrainee(trainee);
        user.setMustChangePassword(false);
        user.setSkills(new HashSet<>(List.of(skills)));
        return userRepository.save(user);
    }

    private static LoginUser login(User user) {
        return new LoginUser(user, false);
    }

    /** JPA の変更を DB に書いてから、JdbcTemplate で数を数える。 */
    private int count(String sql, Object... args) {
        entityManager.flush();
        Integer value = jdbcTemplate.queryForObject(sql, Integer.class, args);
        return value == null ? 0 : value;
    }

    private String periodStatus() {
        entityManager.flush();
        return jdbcTemplate.queryForObject("SELECT status FROM shift_periods WHERE id = ?", String.class, periodId);
    }

    private List<String> recipients(String type) {
        entityManager.flush();
        return jdbcTemplate.queryForList("SELECT u.login_id FROM notifications n JOIN users u ON u.id = n.user_id "
                + "WHERE n.type = ? AND u.login_id LIKE 'fz%' ORDER BY u.login_id", String.class, type);
    }

    private long assignmentIdOf(User staff) {
        entityManager.flush();
        return jdbcTemplate.queryForObject("SELECT id FROM shift_assignments WHERE user_id = ? AND work_date = ? "
                + "AND slot_id = ?", Long.class, staff.getId(), DAY, DAY_SLOT);
    }

    private static String html(MvcResult result) throws Exception {
        return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    // ---------------------------------------------------------------- 流れの各手順

    /** (1) SB-03：期間の全日を送る。D の日勤だけ ○、ほかはすべて ×。 */
    private MvcResult submitRequest(User staff) throws Exception {
        MockHttpServletRequestBuilder request = post("/staff/requests").with(csrf()).with(user(login(staff)))
                .param("periodId", String.valueOf(periodId));
        int index = 0;
        for (LocalDate date = START; !date.isAfter(END); date = date.plusDays(1), index++) {
            String prefix = "days[" + index + "].";
            request = request.param(prefix + "workDate", date.toString())
                    .param(prefix + "mode", "SLOT")
                    .param(prefix + "dayShift", date.equals(DAY) ? "OK" : "NG")
                    .param(prefix + "eveningShift", "NG");
        }
        return mvc.perform(request).andReturn();
    }

    /** (2) BT-02：締切の翌日 0:00:30 に動いたときと同じ日時で締める。 */
    private int runBt02() {
        return periodService.closeExpiredPeriods(BT02_RUN);
    }

    /** (3) SM-06：D の日勤のセルを押して割り当てる。 */
    private MvcResult toggleDayShift(User staff) throws Exception {
        return mvc.perform(post("/manager/periods/" + periodId + "/assignments/toggle").with(csrf())
                .with(user(login(manager))).param("cell", staff.getId() + ":" + DAY + ":" + DAY_SLOT)).andReturn();
    }

    /** (3) SM-06：公開する。 */
    private MvcResult publish() throws Exception {
        return mvc.perform(post("/manager/periods/" + periodId + "/publish").with(csrf())
                .with(user(login(manager)))).andReturn();
    }

    /** (5) SM-07：欠勤を登録する。 */
    private MvcResult registerAbsence(long assignmentId) throws Exception {
        return mvc.perform(post("/manager/absences").with(csrf()).with(user(login(manager)))
                .param("assignmentId", String.valueOf(assignmentId))
                .param("reason", "体調不良").param("noticeMessage", NOTICE)).andReturn();
    }

    /** (1)〜(3) をまとめて行う：A・B が出し、締めて、A・B を D の日勤に割り当てて公開する。 */
    private void submitCloseAssignAndPublish() throws Exception {
        submitRequest(staffA);
        submitRequest(staffB);
        runBt02();
        toggleDayShift(staffA);
        toggleDayShift(staffB);
        publish();
    }

    /** SB-02 を開いて、D のマスのバッジを返す。 */
    private List<ShiftBadge> sb02BadgesOnDay(User staff) throws Exception {
        MvcResult result = mvc.perform(get("/staff/shifts").with(user(login(staff)))
                .param("periodId", String.valueOf(periodId))).andExpect(status().isOk()).andReturn();
        PeriodCalendar calendar = (PeriodCalendar) result.getModelAndView().getModel().get("calendar");
        return calendar.weeks().stream().flatMap(List::stream)
                .filter(day -> day.date().equals(DAY))
                .findFirst().map(CalendarDay::badges).orElseThrow();
    }

    /** SM-06 を開く。 */
    private MvcResult openSm06() throws Exception {
        return mvc.perform(get("/manager/periods/" + periodId).with(user(login(manager))))
                .andExpect(status().isOk()).andReturn();
    }

    // ---------------------------------------------------------------- (1) 希望を出す

    @Test
    void 受付中にバイトが希望を出す_提出状況と希望がDBに残り提出済みになる() throws Exception {
        MvcResult result = submitRequest(staffA);

        assertThat(result.getResponse().getRedirectedUrl()).isEqualTo("/staff/requests?periodId=" + periodId);
        assertThat((Map<String, Object>) result.getFlashMap()).containsEntry("successMessage", "I1302");
        assertThat(count("SELECT COUNT(*) FROM request_submissions WHERE period_id = ? AND user_id = ? "
                + "AND submitted_at IS NOT NULL", periodId, staffA.getId())).isEqualTo(1);
        assertThat(count("SELECT COUNT(*) FROM shift_requests WHERE period_id = ? AND user_id = ?", periodId,
                staffA.getId())).isEqualTo(30);
        assertThat(count("SELECT COUNT(*) FROM shift_requests WHERE period_id = ? AND user_id = ? "
                + "AND work_date = ? AND slot_id = ? AND availability = 'OK'", periodId, staffA.getId(), DAY, DAY_SLOT))
                .isEqualTo(1);
    }

    @Test
    void 公開前にSB02を開く_割当は出ず自分の希望の日勤がグレーで出る() throws Exception {
        submitRequest(staffA);

        List<ShiftBadge> badges = sb02BadgesOnDay(staffA);

        assertThat(badges).extracting(ShiftBadge::type).containsExactly(BadgeType.PENDING);
    }

    // ---------------------------------------------------------------- (2) BT-02 で締める

    @Test
    void 期限を過ぎてBT02が動く_作成中になりお知らせは作らず提出はE1303で止まる() throws Exception {
        submitRequest(staffA);
        int noticesBefore = count("SELECT COUNT(*) FROM notifications n JOIN users u ON u.id = n.user_id "
                + "WHERE u.login_id LIKE 'fz%'");

        int closed = runBt02();
        MvcResult resubmit = submitRequest(staffA);
        MvcResult page = mvc.perform(get("/staff/requests").with(user(login(staffA)))
                .param("periodId", String.valueOf(periodId))).andExpect(status().isOk()).andReturn();

        assertThat(closed).isPositive();
        assertThat(periodStatus()).isEqualTo("CLOSED");
        assertThat(count("SELECT COUNT(*) FROM notifications n JOIN users u ON u.id = n.user_id "
                + "WHERE u.login_id LIKE 'fz%'")).isEqualTo(noticesBefore);
        assertThat((Map<String, Object>) resubmit.getFlashMap()).containsEntry("errorMessage", "E1303");
        RequestPageView view = (RequestPageView) page.getModelAndView().getModel().get("page");
        assertThat(view.editable()).isFalse();
        assertThat(view.submittedAt()).isNotNull();
    }

    // ---------------------------------------------------------------- (3) 割り当てて公開する・(4) お知らせと SB-02

    @Test
    void 締めたあと店長が割り当てる_割当ができお知らせはまだ作らない() throws Exception {
        submitRequest(staffA);
        runBt02();

        MvcResult result = toggleDayShift(staffA);

        assertThat(result.getResponse().getRedirectedUrl()).isEqualTo("/manager/periods/" + periodId);
        assertThat((Map<String, Object>) result.getFlashMap()).doesNotContainKey("errorMessage");
        assertThat(count("SELECT COUNT(*) FROM shift_assignments WHERE period_id = ? AND user_id = ? "
                + "AND work_date = ? AND slot_id = ? AND status = 'ASSIGNED'", periodId, staffA.getId(), DAY, DAY_SLOT))
                .isEqualTo(1);
        assertThat(recipients("CHANGED")).isEmpty();
        assertThat(count("SELECT COUNT(*) FROM operation_logs WHERE action = 'ASSIGNMENT_ADD' AND user_id = ?",
                manager.getId())).isEqualTo(1);
    }

    @Test
    void 割り当てて公開する_公開済みになり有効なバイト全員にPUBLISHEDが届く() throws Exception {
        submitRequest(staffA);
        submitRequest(staffB);
        runBt02();
        toggleDayShift(staffA);
        toggleDayShift(staffB);

        MvcResult result = publish();

        assertThat(result.getResponse().getRedirectedUrl()).isEqualTo("/manager/periods/" + periodId);
        assertThat((Map<String, Object>) result.getFlashMap()).containsEntry("successMessage", "I2608")
                .doesNotContainKey("warningMessage");
        assertThat(periodStatus()).isEqualTo("PUBLISHED");
        assertThat(recipients("PUBLISHED")).containsExactly("fza", "fzb", "fzc", "fze", "fzg");
        Map<String, Object> notice = jdbcTemplate.queryForMap("SELECT n.title, n.body, n.link_url "
                + "FROM notifications n WHERE n.type = 'PUBLISHED' AND n.user_id = ?", staffC.getId());
        assertThat(notice).containsEntry("title", "シフトが公開されました")
                .containsEntry("body", DateTimeUtil.period(START, END) + " のシフトが公開されました。")
                .containsEntry("link_url", "/staff/shifts?periodId=" + periodId);
        assertThat(jdbcTemplate.queryForObject("SELECT detail FROM operation_logs WHERE action = 'SHIFT_PUBLISH' "
                + "AND user_id = ?", String.class, manager.getId()))
                .isEqualTo(START + "〜" + END + " assignments=2");
    }

    @Test
    void 公開後にお知らせを開く_SB02へ移り自分の日勤が出て割当のない人には出ない() throws Exception {
        submitCloseAssignAndPublish();
        entityManager.flush();
        long noticeId = jdbcTemplate.queryForObject("SELECT id FROM notifications WHERE type = 'PUBLISHED' "
                + "AND user_id = ?", Long.class, staffA.getId());

        String notices = html(mvc.perform(get("/notices").with(user(login(staffA)))).andExpect(status().isOk())
                .andReturn());
        MvcResult open = mvc.perform(post("/notices/" + noticeId + "/open").with(csrf()).with(user(login(staffA))))
                .andReturn();
        String sb02 = html(mvc.perform(get(open.getResponse().getRedirectedUrl()).with(user(login(staffA))))
                .andExpect(status().isOk()).andReturn());

        assertThat(notices).contains("シフトが公開されました");
        assertThat(open.getResponse().getRedirectedUrl()).isEqualTo("/staff/shifts?periodId=" + periodId);
        assertThat(count("SELECT COUNT(*) FROM notifications WHERE id = ? AND read_at IS NOT NULL", noticeId))
                .isEqualTo(1);
        assertThat(sb02).contains("公開済み");
        assertThat(sb02BadgesOnDay(staffA)).extracting(ShiftBadge::type).containsExactly(BadgeType.DAY);
        assertThat(sb02BadgesOnDay(staffC)).isEmpty();
    }

    // ---------------------------------------------------------------- (5) 欠勤登録・(6) 欠員通知

    @Test
    void 公開後に欠勤を登録する_条件に合うCとGだけにVACANCYが届き本人にはCHANGEDが届く() throws Exception {
        submitCloseAssignAndPublish();
        long assignmentId = assignmentIdOf(staffA);

        MvcResult result = registerAbsence(assignmentId);

        assertThat(result.getResponse().getRedirectedUrl()).isEqualTo("/manager/periods/" + periodId);
        assertThat((Map<String, Object>) result.getFlashMap()).containsEntry("successMessage", "I2703")
                .doesNotContainKey("warningMessage");
        assertThat((Object[]) result.getFlashMap().get("successArgs")).containsExactly(2);
        assertThat(count("SELECT COUNT(*) FROM shift_assignments WHERE id = ? AND status = 'ABSENT'",
                assignmentId)).isEqualTo(1);
        assertThat(recipients("VACANCY")).containsExactly("fzc", "fzg");
        assertThat(jdbcTemplate.queryForObject("SELECT body FROM notifications WHERE type = 'VACANCY' "
                + "AND user_id = ?", String.class, staffC.getId())).isEqualTo(NOTICE);
        assertThat(recipients("CHANGED")).containsExactly("fza");
        assertThat(jdbcTemplate.queryForObject("SELECT body FROM notifications WHERE type = 'CHANGED' "
                + "AND user_id = ?", String.class, staffA.getId()))
                .isEqualTo(DateTimeUtil.monthDay(DAY) + " 日勤 が欠勤になりました。");
    }

    @Test
    void 欠勤を登録したあと_SB02は欠勤のバッジになりSM06はセルが欠で人数不足の警告が出る() throws Exception {
        submitCloseAssignAndPublish();
        registerAbsence(assignmentIdOf(staffA));

        List<ShiftBadge> badges = sb02BadgesOnDay(staffA);
        MvcResult sm06 = openSm06();

        assertThat(badges).extracting(ShiftBadge::type).containsExactly(BadgeType.ABSENT);
        assertThat(html(sm06)).contains("<span class=\"text-danger\">欠</span>");
        PeriodPageView page = (PeriodPageView) sm06.getModelAndView().getModel().get("page");
        assertThat(page.warnings()).filteredOn(w -> DAY.equals(w.workDate()))
                .extracting(ShiftWarning::type).containsExactly(WarningType.SHORTAGE);
    }
}
