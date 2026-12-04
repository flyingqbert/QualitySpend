import { describe, expect, it } from "vitest";
import { fromCode, OFFLINE } from "@/api/errors";
import { syncConnections } from "./overview";

const conns = [
  { id: "a", status: "connected" },
  { id: "b", status: "connected" },
  { id: "c", status: "needs_reauth" },
];

describe("syncConnections (Sync now)", () => {
  it("adds up every connected bank and skips one that needs re-auth", async () => {
    const seen: string[] = [];
    const t = await syncConnections(conns, async (id) => {
      seen.push(id);
      return { ok: true, value: { added: 2, modified: 1, removed: 0 } };
    });
    expect(seen).toEqual(["a", "b"]);
    expect(t).toEqual({ added: 4, modified: 2, removed: 0 });
  });

  it("a re-auth answer alone isn't an error", async () => {
    const t = await syncConnections(conns, async (id) =>
      id === "a" ? { ok: false, error: fromCode(409, "needs_reauth", null) } : { ok: true, value: { added: 1, modified: 0, removed: 0 } },
    );
    expect(t.added).toBe(1);
  });

  it("re-auth first, then offline: reports offline (not 'synced')", async () => {
    await expect(
      syncConnections(conns, async (id) => ({ ok: false, error: id === "a" ? fromCode(409, "needs_reauth", null) : OFFLINE })),
    ).rejects.toBe(OFFLINE);
  });
});
