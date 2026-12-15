package jp.numajo.fgroup.shift.dto;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

/**
 * SB-07 給料の画面に出す値（20-SB-07 2章・3.1、30-07）。
 *
 * @param payMonth            支払月
 * @param payDate             支払日（支払月の25日）
 * @param titleLabel          見出し（例：2026年12月25日払い）
 * @param fromDate            締め期間の開始（前月16日）
 * @param toDate              締め期間の終了（当月15日）
 * @param rangeLabel          締め期間の表示（例：（11/16〜12/15））
 * @param prevPayMonth        前の支払月（見られる範囲の外なら null）
 * @param nextPayMonth        次の支払月（見られる範囲の外なら null）
 * @param monthlyGoal         月間目標（円。null＝なし）
 * @param monthlyGoalLabel    月間目標の表示（例：50,000円。null なら「未設定」）
 * @param earnedAmount        今日までの給料（円）
 * @param earnedAmountLabel   今日までの給料の表示
 * @param expectedAmount      給料見込（円）
 * @param expectedAmountLabel 給料見込の表示
 * @param earnedPercent       円グラフの今日までの割合（0〜100）
 * @param expectedPercent     円グラフの給料見込の割合（0〜100）
 * @param chartLabel          円グラフの aria-label
 * @param workMinutes         締め期間の実働の合計（分）
 * @param workLabel           実働の合計の表示（例：45時間30分）
 * @param overtimeMinutes     残業の合計（分）
 * @param overtimeLabel       残業の合計の表示
 * @param nightMinutes        深夜の実働の合計（分）
 * @param nightLabel          深夜の合計の表示
 * @param days                内訳（1日1行、日付順）
 * @param unsetWageDays       時給がない日の数
 * @param hasUnpublished      締め期間に公開されていない（またはまだない）募集期間があるか
 */
public record WagePageView(YearMonth payMonth, LocalDate payDate, String titleLabel, LocalDate fromDate,
        LocalDate toDate, String rangeLabel, YearMonth prevPayMonth, YearMonth nextPayMonth, Integer monthlyGoal,
        String monthlyGoalLabel, long earnedAmount, String earnedAmountLabel, long expectedAmount,
        String expectedAmountLabel, int earnedPercent, int expectedPercent, String chartLabel, int workMinutes,
        String workLabel, int overtimeMinutes, String overtimeLabel, int nightMinutes, String nightLabel,
        List<WageDayRow> days, int unsetWageDays, boolean hasUnpublished) {
}
