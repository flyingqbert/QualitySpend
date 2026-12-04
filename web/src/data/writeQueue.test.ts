import { describe, expect, it } from "vitest";
import { WriteQueue } from "./writeQueue";

const deferred = <T,>() => {
  let resolve!: (v: T) => void;
  let reject!: (e: unknown) => void;
  const promise = new Promise<T>((res, rej) => ((resolve = res), (reject = rej)));
  return { promise, resolve, reject };
};

describe("WriteQueue", () => {
  it("runs writes to one id in order, even after a failure; other ids don't wait", async () => {
    const q = new WriteQueue();
    const log: string[] = [];
    const first = deferred<string>();
    const a1 = q.run("a", async () => (log.push("a1 start"), first.promise));
    const a2 = q.run("a", async () => (log.push("a2 start"), "a2"));
    const b1 = q.run("b", async () => (log.push("b1 start"), "b1"));
    await b1;
    expect(log).toEqual(["a1 start", "b1 start"]);
    expect(q.idle).toBe(false);
    first.reject(new Error("boom"));
    await expect(a1).rejects.toThrow("boom");
    expect(await a2).toBe("a2");
    expect(log).toEqual(["a1 start", "b1 start", "a2 start"]);
    expect(q.idle).toBe(true);
  });
});
