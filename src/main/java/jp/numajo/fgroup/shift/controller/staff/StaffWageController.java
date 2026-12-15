package jp.numajo.fgroup.shift.controller.staff;

import java.time.YearMonth;
import java.time.format.DateTimeParseException;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import jp.numajo.fgroup.shift.dto.WagePageView;
import jp.numajo.fgroup.shift.form.MonthlyGoalForm;
import jp.numajo.fgroup.shift.security.LoginUser;
import jp.numajo.fgroup.shift.service.WageService;
import lombok.RequiredArgsConstructor;

/**
 * SB-07 給料。20-SB-07 3章。
 */
@Controller
@RequiredArgsConstructor
@RequestMapping("/staff/wages")
public class StaffWageController {

    private final WageService wageService;

    /**
     * 初期表示（20-SB-07 3.1）。
     *
     * @param payMonth  支払月（yyyy-MM）。ない・形が違う・見られる範囲の外のときは既定の支払月
     * @param loginUser ログイン中のバイト
     * @param model     画面に渡す値
     * @return 給料画面
     */
    @GetMapping
    public String show(@RequestParam(required = false) String payMonth,
                       @AuthenticationPrincipal LoginUser loginUser,
                       Model model) {
        WagePageView page = wageService.getPage(loginUser.getUserId(), toPayMonth(payMonth));
        MonthlyGoalForm form = new MonthlyGoalForm();
        form.setMonthlyGoal(page.monthlyGoal());
        form.setPayMonth(page.payMonth().toString());
        model.addAttribute("page", page);
        model.addAttribute("monthlyGoalForm", form);
        return "staff/wages";
    }

    /**
     * 月間目標の保存（20-SB-07 3.2）。入力エラーなら送られたフォームのまま再表示する。
     *
     * @param form               月間目標の入力
     * @param bindingResult      入力チェックの結果
     * @param loginUser          ログイン中のバイト
     * @param model              画面に渡す値
     * @param redirectAttributes フラッシュ
     * @return 給料画面へのリダイレクト（エラーなら給料画面）
     */
    @PostMapping("/goal")
    public String saveGoal(@Validated @ModelAttribute("monthlyGoalForm") MonthlyGoalForm form,
                           BindingResult bindingResult,
                           @AuthenticationPrincipal LoginUser loginUser,
                           Model model, RedirectAttributes redirectAttributes) {
        // 送られた文字をそのまま URL に入れず、3.1-1 と同じ手順で決めた支払月を使う
        YearMonth payMonth = toPayMonth(form.getPayMonth());
        if (bindingResult.hasErrors()) {
            model.addAttribute("page", wageService.getPage(loginUser.getUserId(), payMonth));
            return "staff/wages";
        }
        wageService.saveGoal(loginUser.getUserId(), form.getMonthlyGoal());
        redirectAttributes.addFlashAttribute("successMessage", form.getMonthlyGoal() != null ? "I1703" : "I1704");
        return "redirect:/staff/wages?payMonth=" + payMonth;
    }

    /** 支払月を決める（20-SB-07 3.1-1）。null・形が違う・見られる範囲の外なら既定の支払月。 */
    private YearMonth toPayMonth(String payMonth) {
        YearMonth defaultPayMonth = wageService.defaultPayMonth();
        if (payMonth == null) {
            return defaultPayMonth;
        }
        try {
            YearMonth parsed = YearMonth.parse(payMonth);
            return WageService.isViewable(parsed, defaultPayMonth) ? parsed : defaultPayMonth;
        } catch (DateTimeParseException e) {
            return defaultPayMonth;
        }
    }
}
