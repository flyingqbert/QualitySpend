/**
 * `qs/no-money-math` (eslint/no-money-math.mjs): arithmetic on money, basis points, goal and retirement fields is an
 * error outside src/display; reading, comparing and passing them along is fine.
 */
import { RuleTester } from "eslint";
import { describe, it } from "vitest";
import { noMoneyMath } from "../eslint/no-money-math.mjs";

RuleTester.describe = describe;
RuleTester.it = it;
RuleTester.itOnly = it.only;

const tester = new RuleTester({ languageOptions: { ecmaVersion: 2024, sourceType: "module" } });
const error = (name: string) => ({ messageId: "math", data: { name } });

tester.run("no-money-math", noMoneyMath, {
  valid: [
    "const text = formatMoney(line.spentCents);",
    "if (b.leftCents < 0) over = true;",
    "const same = a.budgetCents === b.monthlyBudgetCents;",
    "const body = { amountCents: cents };",
    "const n = data.needsReviewCount - hidden;",
    "const fill = Math.min(100, Math.max(0, percent));",
    "total.added += r.value.added;",
    "const i = position + 1;",
    "const label = `${line.categoryName}: ${formatMoney(line.spentCents)}`;",
  ],
  invalid: [
    { code: "const left = line.budgetCents - line.spentCents;", errors: [error("budgetCents")] },
    { code: "const total = lines.reduce((s, l) => s + l.spentCents, 0);", errors: [error("spentCents")] },
    { code: "const abs = Math.abs(line.remainingCents);", errors: [error("remainingCents")] },
    { code: "const neg = -leftCents;", errors: [error("leftCents")] },
    { code: "totalCents += 5;", errors: [error("totalCents")] },
    { code: "amountCents++;", errors: [error("amountCents")] },
    { code: "const rate = settings.taxRateBp / 100;", errors: [error("taxRateBp")] },
    { code: "const pct = p.contributionBp * 2;", errors: [error("contributionBp")] },
    { code: "const left = goal.goalCents - goal.savedCents;", errors: [error("goalCents")] },
    { code: "const years = p.withdrawalAge - age;", errors: [error("withdrawalAge")] },
    { code: "const next = g.scheduleDay + 1;", errors: [error("scheduleDay")] },
    { code: "const end = chart?.endYear - 1;", errors: [error("endYear")] },
    { code: 'const x = line["spentCents"] * 2;', errors: [error("spentCents")] },
  ],
});
