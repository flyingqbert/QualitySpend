import { describe, expect, it } from "vitest";
import { recentMonths } from "@/display";
import { overviewMonth } from "./month";

const options = recentMonths("2026-11-28", 12); // 2026-11 back to 2025-12

describe("overviewMonth (?month=)", () => {
  it("keeps a month the picker offers", () => {
    expect(overviewMonth("2026-10", options, "2026-11")).toBe("2026-10");
    expect(overviewMonth("2025-12", options, "2026-11")).toBe("2025-12");
  });

  it.each([null, "", "2026-00", "2026-13", "2026-1", "2026-10-01", "nope", "2025-11", "2026-12", "2030-01"])(
    "falls back to this month for %s",
    (param) => {
      expect(overviewMonth(param, options, "2026-11")).toBe("2026-11");
    },
  );
});
