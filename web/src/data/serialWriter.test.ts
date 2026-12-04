import { describe, expect, it } from "vitest";
import { SerialWriter } from "./serialWriter";

/** Writes go out one at a time, in order, a failure doesn't stop the next, and onIdle waits for the last one. */
describe("SerialWriter", () => {
  it("sends in order, after a failure too, and settles once idle", async () => {
    const log: string[] = [];
    let idle = 0;
    const w = new SerialWriter(() => idle++);
    let open!: () => void;
    const gate = new Promise<void>((r) => (open = r));
    const a = w.run(async () => {
      await gate;
      log.push("a");
      throw new Error("no");
    });
    const b = w.run(async () => {
      log.push("b");
      return 2;
    });
    expect(w.inFlight).toBe(2);
    const settleA = a.catch(() => w.settled());
    open();
    await settleA;
    expect(idle).toBe(0); // b is still in flight
    expect(await b).toBe(2);
    w.settled();
    expect(log).toEqual(["a", "b"]);
    expect(idle).toBe(1);
    expect(w.inFlight).toBe(0);
  });
});
