import { describe, expect, it } from "vitest";
import { LatestWinsSaves } from "./latestWins";

/**
 * Twin of `:shared` `LatestWinsSaves` (Plan529RepositoryTest's scenarios): optimistic; one save in flight per key; edits
 * made meanwhile replace the single queued save; a failure rolls back to the last confirmed value only when nothing
 * newer is pending; a refresh started before a save (or with one pending) keeps that key's on-screen value.
 */

type Deferred = { resolve: (v: number) => void; reject: (e: Error) => void };

function harness(initial = 0) {
  const saves = new LatestWinsSaves<number>();
  let shown = initial;
  const sent: number[] = [];
  const answers: Deferred[] = [];
  const save = (value: number, key = "a") =>
    saves.save<number, Error>({
      key,
      value,
      shown,
      show: (v) => (shown = v),
      send: (v) => {
        sent.push(v);
        return new Promise<number>((resolve, reject) => answers.push({ resolve, reject }));
      },
      confirmedFrom: (r) => r,
      onConfirmed: (r) => (shown = r),
    });
  return { saves, save, sent, answers, shown: () => shown };
}

/** Lets queued sends start. */
const settle = () => new Promise((r) => setTimeout(r, 0));

describe("LatestWinsSaves", () => {
  it("shows at once and confirms with the server's answer", async () => {
    const h = harness();
    const r = h.save(1);
    expect(h.shown()).toBe(1);
    await settle();
    h.answers[0]!.resolve(1);
    await expect(r).resolves.toBeNull();
    expect(h.shown()).toBe(1);
  });

  it("the first failing while a newer one is pending: no rollback, ends on the newer", async () => {
    const h = harness();
    const r1 = h.save(1);
    await settle();
    const r2 = h.save(2);
    h.answers[0]!.reject(new Error("boom"));
    await expect(r1).resolves.toBeNull();
    expect(h.shown()).toBe(2);
    await settle();
    h.answers[1]!.resolve(2);
    await expect(r2).resolves.toBeNull();
    expect(h.sent).toEqual([1, 2]);
    expect(h.shown()).toBe(2);
  });

  it("the second failing after the first succeeded rolls back to the first", async () => {
    const h = harness();
    void h.save(1);
    await settle();
    const r2 = h.save(2);
    h.answers[0]!.resolve(1);
    await settle();
    expect(h.shown()).toBe(2);
    h.answers[1]!.reject(new Error("boom"));
    await expect(r2).resolves.toBeInstanceOf(Error);
    expect(h.shown()).toBe(1);
  });

  it("both failing roll back to the original", async () => {
    const h = harness(7);
    void h.save(1);
    await settle();
    const r2 = h.save(2);
    h.answers[0]!.reject(new Error("boom"));
    await settle();
    h.answers[1]!.reject(new Error("boom"));
    await expect(r2).resolves.toBeInstanceOf(Error);
    expect(h.shown()).toBe(7);
  });

  it("an older queued save is skipped: only the newest is sent next", async () => {
    const h = harness();
    void h.save(1);
    await settle();
    const r2 = h.save(2);
    const r3 = h.save(3);
    h.answers[0]!.resolve(1);
    await expect(r2).resolves.toBeNull();
    await settle();
    h.answers[1]!.resolve(3);
    await expect(r3).resolves.toBeNull();
    expect(h.sent).toEqual([1, 3]);
    expect(h.shown()).toBe(3);
  });

  it("an older save succeeding late doesn't replace the newer value on screen", async () => {
    const h = harness();
    void h.save(1);
    await settle();
    void h.save(2);
    h.answers[0]!.resolve(1);
    await settle();
    expect(h.shown()).toBe(2);
  });

  it("keys are independent", async () => {
    const h = harness();
    void h.save(1, "a");
    void h.save(2, "b");
    await settle();
    expect(h.sent).toEqual([1, 2]);
  });

  it("kept: a key with a pending save, or one shown after the refresh's stamp", async () => {
    const h = harness();
    const before = h.saves.stamp();
    expect(h.saves.kept(before).size).toBe(0);
    const r = h.save(1);
    expect(h.saves.pending("a")).toBe(true);
    expect([...h.saves.kept(before)]).toEqual(["a"]);
    await settle();
    h.answers[0]!.resolve(1);
    await r;
    expect(h.saves.pending("a")).toBe(false);
    // A refresh stamped before the save landed still keeps it (the server copy may be older).
    expect([...h.saves.kept(before)]).toEqual(["a"]);
    // One stamped after: nothing to keep.
    expect(h.saves.kept(h.saves.stamp()).size).toBe(0);
  });

  it("a rollback counts as shown after the stamp", async () => {
    const h = harness(5);
    const r = h.save(1);
    await settle();
    const stamp = h.saves.stamp();
    h.answers[0]!.reject(new Error("boom"));
    await r;
    expect(h.shown()).toBe(5);
    expect([...h.saves.kept(stamp)]).toEqual(["a"]);
  });
});
