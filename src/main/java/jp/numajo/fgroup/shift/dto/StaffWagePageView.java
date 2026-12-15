package jp.numajo.fgroup.shift.dto;

import java.util.List;

/**
 * SM-03-1 時給設定の画面に出す値（30-07 4章）。
 *
 * @param staffId   対象のバイトのユーザーID
 * @param staffName 対象のバイトの氏名
 * @param rows      時給の表（適用開始日の新しい順）
 */
public record StaffWagePageView(Long staffId, String staffName, List<StaffWageRow> rows) {
}
