package jp.numajo.fgroup.shift.controller.manager;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import jp.numajo.fgroup.shift.dto.StaffWageRow;
import jp.numajo.fgroup.shift.exception.BusinessException;
import jp.numajo.fgroup.shift.form.StaffWageForm;
import jp.numajo.fgroup.shift.security.LoginUser;
import jp.numajo.fgroup.shift.service.StaffWageService;
import lombok.RequiredArgsConstructor;

/**
 * SM-03-1 時給設定。20-SM-03-1 3章。
 */
@Controller
@RequiredArgsConstructor
@RequestMapping("/manager/staff/{id}/wages")
public class ManagerStaffWageController {

    private static final String VIEW = "manager/staff-wages";
    private static final String FORM = "staffWageForm";

    private final StaffWageService staffWageService;

    /** 初期表示（20-SM-03-1 3.1）。editId があれば、その行の値を入れた変更の形にする。 */
    @GetMapping
    public String show(@PathVariable Long id,
                       @RequestParam(required = false) Long editId,
                       Model model) {
        model.addAttribute("page", staffWageService.getPage(id));
        StaffWageForm form = new StaffWageForm();
        if (editId != null) {
            StaffWageRow row = staffWageService.getRow(id, editId);
            form.setStartDate(row.startDate());
            form.setEndDate(row.endDate());
            form.setHourlyWage(row.hourlyWage());
        }
        model.addAttribute(FORM, form);
        model.addAttribute("editId", editId);
        return VIEW;
    }

    /** 追加（20-SM-03-1 3.2）。入力チェック・業務エラーは、入れた値のまま再表示する。 */
    @PostMapping
    public String create(@PathVariable Long id,
                         @Validated @ModelAttribute(FORM) StaffWageForm form,
                         BindingResult bindingResult,
                         @AuthenticationPrincipal LoginUser loginUser,
                         Model model, RedirectAttributes redirectAttributes) {
        if (!bindingResult.hasErrors()) {
            try {
                staffWageService.create(id, form.getStartDate(), form.getEndDate(), form.getHourlyWage(),
                        loginUser.getUserId());
                redirectAttributes.addFlashAttribute("successMessage", "I2206");
                return redirect(id);
            } catch (BusinessException e) {
                rejectBusinessError(bindingResult, e);
            }
        }
        return redisplay(id, null, model);
    }

    /** 変更（20-SM-03-1 3.3）。エラーのときは editId を入れて再表示する。 */
    @PostMapping("/{wageId}")
    public String update(@PathVariable Long id,
                         @PathVariable Long wageId,
                         @Validated @ModelAttribute(FORM) StaffWageForm form,
                         BindingResult bindingResult,
                         @AuthenticationPrincipal LoginUser loginUser,
                         Model model, RedirectAttributes redirectAttributes) {
        if (!bindingResult.hasErrors()) {
            try {
                staffWageService.update(id, wageId, form.getStartDate(), form.getEndDate(),
                        form.getHourlyWage(), loginUser.getUserId());
                redirectAttributes.addFlashAttribute("successMessage", "I2207");
                return redirect(id);
            } catch (BusinessException e) {
                rejectBusinessError(bindingResult, e);
            }
        }
        return redisplay(id, wageId, model);
    }

    /** 削除（20-SM-03-1 3.4）。 */
    @PostMapping("/{wageId}/delete")
    public String delete(@PathVariable Long id,
                         @PathVariable Long wageId,
                         @AuthenticationPrincipal LoginUser loginUser,
                         RedirectAttributes redirectAttributes) {
        staffWageService.delete(id, wageId, loginUser.getUserId());
        redirectAttributes.addFlashAttribute("successMessage", "I2208");
        return redirect(id);
    }

    /**
     * 業務エラーを項目のエラーにする（20-00 2.2 のパターン A）。
     * E2214（期間の重なり）は適用開始日、それ以外（E2213）は適用終了日に付ける。
     */
    private static void rejectBusinessError(BindingResult bindingResult, BusinessException e) {
        String field = "E2214".equals(e.getMessageCode()) ? "startDate" : "endDate";
        bindingResult.rejectValue(field, e.getMessageCode(), e.getArgs(), null);
    }

    /** 表を入れ直して、送られたフォームのまま再表示する。 */
    private String redisplay(Long id, Long editId, Model model) {
        model.addAttribute("page", staffWageService.getPage(id));
        model.addAttribute("editId", editId);
        return VIEW;
    }

    private static String redirect(Long id) {
        return "redirect:/manager/staff/" + id + "/wages";
    }
}
