/**
 * Golden parity for Overview (PLAN §8): the TypeScript ports of the `:shared` words the Overview cards show equal what
 * `:shared` produces from the server's derived values (test/golden/overview.json, `pnpm golden`).
 */
import { describe, expect, it } from "vitest";
import {
  bankLogo,
  budgetLineDisplay,
  budgetSummary,
  connectionSyncDetail,
  connectionTitle,
  goalRowDisplay,
  OVERVIEW_RECENT,
  OVERVIEW_SYNC_UP_TO_DATE,
  overviewBudgetBarLabel,
  overviewBudgetBarState,
  overviewFixA11y,
  overviewLoadErrorBody,
  overviewManageConnection,
  overviewReauthTitle,
  overviewReviewTitle,
  overviewSpentCardLink,
  overviewSpentIn,
  overviewSyncResult,
  overviewSyncOutcomeText,
  retirementDollars,
  retirementOverview,
  savingTotalText,
  topCategories,
  SPENDING_CHART,
  SPENDING_GRAPH_DEFAULT,
  SPENDING_GRAPH_KEY,
  SPENDING_GRAPHS,
  spendingChart,
} from "@/display";
import { fromCode, OFFLINE } from "@/api/errors";
import golden from "./golden/overview.json";
import overview from "./fixtures/overview-2026-11.json";
import retirement from "./fixtures/retirement.json";

describe("Spent card's graph", () => {
  const g = golden.spendingChart;
  it("the choices, their stored ids and the labels", () => {
    expect(SPENDING_GRAPHS).toEqual(g.options);
    expect(SPENDING_GRAPH_KEY).toBe(g.prefKey);
    expect(SPENDING_GRAPH_DEFAULT).toBe(g.default);
    expect(SPENDING_CHART).toEqual({ settingsA11y: g.settingsA11y, sheetTitle: g.sheetTitle, dailyKey: g.dailyKey });
  });
  it.each(g.cases)("$case", (c) => {
    const m = spendingChart(c.days, c.month, c.isCurrentMonth);
    if (!c.chart) return expect(m).toBeNull();
    const each = (say: (day: number) => string) => Array.from({ length: m!.days }, (_, i) => say(i + 1));
    const { totalAt, dailyAt, totals, previousTotals, ...rest } = m!;
    expect({ ...rest, totalAt: each(totalAt), dailyAt: each(dailyAt) }).toEqual(c.chart);
    expect({ totalsCents: totals, previousTotalsCents: previousTotals }).toEqual(c.days);
  });
});

describe("Spent card", () => {
  it.each(golden.summaries)("$today $ofText $totalCaption", (c) => {
    const s = budgetSummary(c.budget);
    expect(s.hasBudgets).toBe(c.hasBudgets);
    expect(s.daysLeftText).toBe(c.daysLeftText);
    expect(s.totalSpentText).toBe(c.totalSpentText);
    expect(s.totalCaption).toBe(c.totalCaption);
    if (!c.hasBudgets) return;
    expect(s.spentText).toBe(c.spentText);
    expect(s.ofText).toBe(c.ofText);
    expect(s.leftText).toBe(c.leftText);
    expect(s.over).toBe(c.over);
    expect(s.percent).toBe(c.percent);
  });
  it("the fixture is the first case", () => expect(overview.budget).toEqual(golden.summaries[0]!.budget));
});

describe("Top categories", () => {
  it("most spent first, four of them", () => expect(topCategories(overview.budget.lines).map((l) => l.categoryId)).toEqual(golden.topCategoryIds));
  it.each(golden.lines)("$name", (c) => {
    const d = budgetLineDisplay(c.line);
    expect(d.name).toBe(c.name);
    expect(d.spentText).toBe(c.spentText);
    expect(d.ofText).toBe(c.ofText);
    expect(d.statusText).toBe(c.statusText);
    expect(d.over).toBe(c.over);
    expect(d.percent).toBe(c.percent);
    expect(d.accessibilityText).toBe(c.accessibilityText);
  });
});

describe("Saving card", () => {
  it("total", () => expect(savingTotalText(overview.goalsSummary)).toBe(golden.saving.totalText));
  it.each(golden.saving.goals)("$goal.name $statusText", (c) => {
    const d = goalRowDisplay(c.goal);
    expect(d.savedText).toBe(c.savedText);
    expect(d.ofText).toBe(c.ofText);
    expect(d.statusText).toBe(c.statusText);
    expect(d.percent).toBe(c.percent);
    expect(d.reached).toBe(c.reached);
    expect(d.savingPaused).toBe(c.savingPaused);
    expect(d.accessibilityText).toBe(c.accessibilityText);
    expect(d.barLabel).toBe(c.barLabel);
    expect(d.barState).toBe(c.barState);
  });
});

describe("Retirement card", () => {
  it.each(golden.retirement.map((r, i) => ({ ...r, i })))("case $i", (c) => {
    expect(retirementOverview(c.retirement.projection, "shown")).toEqual(c.overview);
    // Hide balances: the token and "hidden", from the same projection.
    const hidden = retirementOverview(c.retirement.projection, "hidden");
    expect(hidden).toEqual(c.overviewHidden);
    if (hidden) {
      expect(`${hidden.balance} ${hidden.monthly}`).not.toMatch(/\$\d/);
      expect(hidden.description).not.toMatch(/\$\d/);
      expect(hidden.description).not.toContain("•");
    }
  });
  it("the fixture is the first case", () => expect(retirement).toEqual(golden.retirement[0]!.retirement));
  it.each(golden.dollars)("$cents", (c) => expect(retirementDollars(c.cents)).toBe(c.text));
});

describe("account card", () => {
  it.each(golden.connections)("$connection.id", (c) => {
    expect(connectionTitle(c.connection)).toBe(c.title);
    expect(connectionSyncDetail(c.connection, golden.now)).toBe(c.syncDetail);
    expect(bankLogo(c.connection)).toEqual(c.bankLogo);
  });
});

describe("Overview sentences (OverviewDisplay)", () => {
  const w = golden.words;
  it("constants", () => {
    expect(OVERVIEW_RECENT).toBe(w.recent);
    expect(OVERVIEW_SYNC_UP_TO_DATE).toBe(w.syncUpToDate);
  });
  it.each(w.counts)("count $n", (c) => {
    expect(overviewReviewTitle(c.n)).toBe(c.reviewTitle);
    expect(overviewSpentCardLink(c.n, true)).toEqual(c.linkCurrent);
    expect(overviewSpentCardLink(c.n, false)).toEqual(c.linkOtherMonth);
    expect(overviewSyncResult(c.n)).toBe(c.syncResult);
  });
  it.each(w.connectionNames)("$name", (c) => {
    expect(overviewReauthTitle(c.name)).toBe(c.reauthTitle);
    expect(overviewFixA11y(c.name)).toBe(c.fixA11y);
    expect(overviewManageConnection(c.name)).toBe(c.manageConnection);
  });
  it.each(w.months)("$monthName", (m) => {
    expect(overviewSpentIn(m.monthName)).toBe(m.spentIn);
    expect(overviewBudgetBarLabel(m.monthName)).toBe(m.budgetBarLabel);
  });
  it.each(w.barStates)("$text", (b) => expect(overviewBudgetBarState(b.percent, b.leftText)).toBe(b.text));
  it.each(w.loadErrorBodies.map((c, i) => ({ ...c, i })))("error body $i", (c) => {
    const e = "offline" in c ? OFFLINE : fromCode(c.status!, c.code ?? null, c.message ?? null);
    expect(overviewLoadErrorBody(e)).toBe(c.body);
  });
});

describe("Sync now across banks (OverviewDisplay.syncOutcome)", () => {
  it.each(golden.words.syncOutcomes)("$case", (c) => {
    expect(overviewSyncOutcomeText(c.added, c.synced, c.failed, c.firstReadMessage, c.reauth)).toBe(c.text);
  });
});
