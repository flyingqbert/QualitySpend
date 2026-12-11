import { describe, expect, it } from "vitest";
import { isMonth, monthOptions, overviewHref, overviewMonth } from "./month";

describe("overviewMonth (?month=)", () => {
  it("keeps any month that has started, however old (Year in review links to them)", () => {
    expect(overviewMonth("2026-11", "2026-11")).toBe("2026-11");
    expect(overviewMonth("2026-10", "2026-11")).toBe("2026-10");
    expect(overviewMonth("2025-11", "2026-11")).toBe("2025-11");
    expect(overviewMonth("2019-01", "2026-11")).toBe("2019-01");
  });

  it.each([null, "", "2026-00", "2026-13", "2026-1", "2026-10-01", "nope", "0000-01", "1899-12", "2026-12", "2030-01"])(
    "falls back to this month for %s",
    (param) => {
      expect(overviewMonth(param, "2026-11")).toBe("2026-11");
    },
  );
});

describe("monthOptions (the switcher)", () => {
  const today = "2026-11-28";
  it("this month and the 11 before", () => {
    const options = monthOptions(today, 12, "2026-11");
    expect(options).toHaveLength(12);
    expect([options[0], options.at(-1)]).toEqual(["2026-11", "2025-12"]);
  });
  it("on an older month, back through January of its year, so it can be stepped from", () => {
    for (const shown of ["2025-11", "2025-01"]) {
      const options = monthOptions(today, 12, shown);
      expect(options).toContain(shown);
      expect(options.at(-1)).toBe("2025-01");
    }
    expect(monthOptions(today, 36, "2025-06")).toHaveLength(36);
  });
});

it("overviewHref: this month is the plain page", () => {
  expect(overviewHref("2026-11", "2026-11")).toBe("/");
  expect(overviewHref("2025-03", "2026-11")).toBe("/?month=2025-03");
});

it("isMonth", () => {
  expect(["2026-11", "1900-01", "2026-12"].every(isMonth)).toBe(true);
  expect(["2026-13", "26-11", null].some(isMonth)).toBe(false);
});
