/**
 * Golden parity for the split editor's live balance (PLAN §10 P3): src/display/split.ts, the one helper allowed to add
 * money up outside the formatters, equals `:shared` `splitBalance` / `splitAutoAmount` (test/golden/split.json).
 */
import { describe, expect, it } from "vitest";
import { formatMoney, splitAutoAmount, splitBalance, typedSplitBalance } from "@/display";
import golden from "./golden/split.json";

describe.each(golden.cases)("$totalCents split as $lineCents", (c) => {
  it("balance", () => {
    expect(splitBalance(c.totalCents, c.lineCents)).toEqual({
      allocatedCents: c.allocatedCents,
      remainingCents: c.remainingCents,
      fullyAllocated: c.fullyAllocated,
      text: c.text,
    });
    expect(formatMoney(splitBalance(c.totalCents, c.lineCents).allocatedCents)).toBe(c.allocatedText);
  });
  it("auto line", () => expect(splitAutoAmount(c.totalCents, c.lineCents)).toBe(c.autoCents));
});

describe("typed lines", () => {
  it("count anything that isn't an amount as $0", () => {
    expect(typedSplitBalance(6419, ["38.20", "abc", ""]).text).toBe("$25.99 left to assign");
    expect(typedSplitBalance(6419, ["$38.20", "25.99"]).fullyAllocated).toBe(true);
  });
});
