import { describe, expect, it } from "vitest";
import fixture from "../../../test/fixtures/transactions.json";
import type { Txn } from "@/data/txnFilter";
import { nextInQueue, previousInQueue } from "./queueOrder";

const queue = (fixture.items as Txn[]).filter((t) => t.needsReview);
const ids = (ts: (Txn | null)[]) => ts.map((t) => t?.id ?? null);

describe("queue order", () => {
  it("next is the row after, wrapping to the top, skipping what the caller skips", () => {
    expect(ids([nextInQueue(queue, "txn-chipotle")])).toEqual(["txn-amazon"]);
    expect(ids([nextInQueue(queue, "txn-barnes")])).toEqual(["txn-chipotle"]);
    expect(ids([nextInQueue(queue, "txn-gone")])).toEqual(["txn-chipotle"]);
    expect(ids([nextInQueue(queue, "txn-chipotle", (t) => t.id === "txn-amazon")])).toEqual(["txn-caribou"]);
    expect(nextInQueue(queue.slice(0, 1), "txn-chipotle")).toBeNull();
  });
  it("previous stops at the top", () => {
    expect(ids([previousInQueue(queue, "txn-amazon"), previousInQueue(queue, "txn-chipotle")])).toEqual(["txn-chipotle", null]);
  });
});
