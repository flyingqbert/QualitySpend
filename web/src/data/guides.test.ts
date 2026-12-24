import { QueryClient } from "@tanstack/react-query";
import createClient from "openapi-fetch";
import { beforeEach, describe, expect, it } from "vitest";
import type { ApiPaths } from "@/api/client";
import { accountKeys } from "./account";
import { markGuideSeen, pendingGuides, withPendingGuides } from "./guides";

/**
 * `markGuideSeen`'s answers (design/onboarding/plan.md §7.1, shared `GuideSeenTest`): pending first, seen at once; a
 * 2xx or 400 clears it; 401, 5xx and offline keep it for the next `me`; pending is per person.
 */

type Answer = number | "offline";

function api(answer: { now: Answer }, puts: string[]) {
  return createClient<ApiPaths>({
    baseUrl: "http://api.test",
    fetch: async (req) => {
      puts.push(new URL(req.url).pathname);
      if (answer.now === "offline") throw new TypeError("Failed to fetch");
      if (answer.now === 204) return new Response(null, { status: 204 });
      const code = answer.now === 400 ? "bad_request" : answer.now === 401 ? "unauthorized" : "internal";
      return Response.json({ code, message: "no", field: null }, { status: answer.now });
    },
  });
}

const me = (userId: string, seenGuides: string[] | null = []) => ({ userId, seenGuides });

beforeEach(() => localStorage.clear());

describe("markGuideSeen", () => {
  it.each<[Answer, boolean]>([
    [204, false],
    [400, false],
    [401, true],
    [500, true],
    ["offline", true],
  ])("answer %s: still pending %s; seen at once either way", async (answer, kept) => {
    const puts: string[] = [];
    const qc = new QueryClient();
    qc.setQueryData(accountKeys.me, me("p1"));
    const r = await markGuideSeen(api({ now: answer }, puts), qc, "welcome_web");
    expect(r.ok).toBe(!kept);
    expect(puts).toEqual(["/v1/me/guides/welcome_web"]);
    expect(qc.getQueryData<{ seenGuides: string[] }>(accountKeys.me)?.seenGuides).toEqual(["welcome_web"]);
    expect([...pendingGuides("p1")]).toEqual(kept ? ["welcome_web"] : []);
  });

  it("a pending guide survives a reload and is sent on the next me, for that person only", async () => {
    const answer = { now: 500 as Answer };
    const puts: string[] = [];
    const qc = new QueryClient();
    qc.setQueryData(accountKeys.me, me("p1"));
    await markGuideSeen(api(answer, puts), qc, "bills");
    // Someone else signs in on this browser: nothing of p1's is theirs.
    const other = new QueryClient();
    expect(withPendingGuides(api(answer, puts), other, me("p2")).seenGuides).toEqual([]);
    expect(puts).toHaveLength(1);
    // p1 again, after a reload (a new cache): seen here at once, sent again, and cleared once saved.
    answer.now = 204;
    const again = new QueryClient();
    expect(withPendingGuides(api(answer, puts), again, me("p1")).seenGuides).toEqual(["bills"]);
    await new Promise((r) => setTimeout(r, 0));
    expect(puts).toHaveLength(2);
    expect([...pendingGuides("p1")]).toEqual([]);
  });

  it("an older server's null seenGuides stays null, and the entry still retries", () => {
    localStorage.setItem("pending_guides_p1", JSON.stringify(["welcome_web"]));
    const puts: string[] = [];
    expect(withPendingGuides(api({ now: 500 }, puts), new QueryClient(), me("p1", null)).seenGuides).toBeNull();
    expect(puts).toEqual(["/v1/me/guides/welcome_web"]);
  });
});
