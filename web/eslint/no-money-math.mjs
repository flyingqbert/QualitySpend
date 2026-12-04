/**
 * `qs/no-money-math` (PLAN §10 P3): screens and data code never do arithmetic on money, basis points, or goal and
 * retirement figures. Totals, lefts, percents and projections are the server's (CONTRACT.md › Derived values are
 * server-computed); the only client math lives in `src/display` formatters (words, bar shares, typed totals) and the
 * split-balance helper, which the config leaves out of this rule.
 *
 * Flags `+ - * / % **` (and their `=` forms, `++`/`--`, unary `-`/`+`, and `Math.abs/min/max/round/floor/ceil/trunc`)
 * when an operand is a `*Cents` or `*Bp` field or variable, or one of the goal / retirement fields below.
 * Comparisons (`<`, `===`) are fine: they read a number, they don't make one.
 */

const SUFFIX = /(Cents|Bp)$/;

/** Goal and retirement fields without a money suffix (api/openapi.yaml: SavingsGoalDto, GoalDerivedDto, Retirement*). */
export const GOAL_AND_RETIREMENT_FIELDS = new Set([
  "scheduleDay",
  "paycheckEvery",
  "everyMonths",
  "paychecksAway",
  "withdrawalAge",
  "retirementYears",
  "yearsWorking",
  "yearsWaiting",
  "stopAge",
  "withdrawalStartAge",
  "withdrawalStartYear",
  "endAge",
  "endYear",
]);

const ARITHMETIC = new Set(["+", "-", "*", "/", "%", "**"]);
const COMPOUND = new Set(["+=", "-=", "*=", "/=", "%=", "**="]);
const MATH = new Set(["abs", "min", "max", "round", "floor", "ceil", "trunc"]);

/** The field or variable name an operand reads, looking through `!`, `as`, `?.` and parentheses. */
function nameOf(node) {
  if (!node) return null;
  switch (node.type) {
    case "Identifier":
      return node.name;
    case "MemberExpression":
      if (!node.computed && node.property.type === "Identifier") return node.property.name;
      if (node.computed && node.property.type === "Literal" && typeof node.property.value === "string") return node.property.value;
      return null;
    case "ChainExpression":
    case "TSNonNullExpression":
    case "TSAsExpression":
    case "TSSatisfiesExpression":
      return nameOf(node.expression);
    default:
      return null;
  }
}

const isGuarded = (name) => name !== null && (SUFFIX.test(name) || GOAL_AND_RETIREMENT_FIELDS.has(name));

/** @type {import("eslint").Rule.RuleModule} */
export const noMoneyMath = {
  meta: {
    type: "problem",
    docs: { description: "No arithmetic on money, basis points, goal or retirement fields outside src/display" },
    schema: [],
    messages: {
      math: "Arithmetic on `{{name}}`: use the server's figure, or word it with a src/display formatter (CONTRACT.md › Derived values are server-computed).",
    },
  },
  create(context) {
    const report = (node, operands) => {
      const name = operands.map(nameOf).find(isGuarded);
      if (name) context.report({ node, messageId: "math", data: { name } });
    };
    return {
      BinaryExpression(node) {
        if (ARITHMETIC.has(node.operator)) report(node, [node.left, node.right]);
      },
      AssignmentExpression(node) {
        if (COMPOUND.has(node.operator)) report(node, [node.left, node.right]);
      },
      UpdateExpression(node) {
        report(node, [node.argument]);
      },
      UnaryExpression(node) {
        if (node.operator === "-" || node.operator === "+") report(node, [node.argument]);
      },
      CallExpression(node) {
        const c = node.callee;
        if (c.type === "MemberExpression" && !c.computed && c.object.type === "Identifier" && c.object.name === "Math" && MATH.has(c.property.name)) {
          report(node, node.arguments);
        }
      },
    };
  },
};

const plugin = { rules: { "no-money-math": noMoneyMath } };

export default plugin;
