/**
 * The fake follows the server: every call in test/golden/bills-rules.json (written by the backend's
 * BillsRulesGoldenTest from real answers) gets the same answer. If one fails, fix the fake, never the file.
 */
import { describe, expect, it } from "vitest";
import golden from "../golden/bills-rules.json";
import { FakeBillsServer, type FakeBillsStart } from "./billsServer";

const start = (c: (typeof golden.cases)[number]) => ({ ...c.start, date: "2026-12-20" }) as FakeBillsStart;

describe("bills-rules.json", () => {
  it("has every case", () => expect(golden.cases.length).toBe(41));

  it.each(golden.cases)("$name", (c) => {
    const server = new FakeBillsServer(start(c));
    c.calls.forEach((call, i) => {
      expect(server.handle(call.method, call.path, call.body), `call ${i + 1}: ${call.method} ${call.path}`).toEqual({ status: call.status, body: call.response });
    });
  });

  it("each server starts fresh, and leaves the start it was given alone", () => {
    const c = golden.cases.find((x) => x.name === "withholding: the worked example")!;
    const before = structuredClone(c.start);
    for (let run = 0; run < 2; run++) {
      const server = new FakeBillsServer(start(c));
      expect(c.calls.map((call) => server.handle(call.method, call.path, call.body)?.body)).toEqual(c.calls.map((call) => call.response));
    }
    expect(c.start).toEqual(before);
  });
});

describe("FakeBillsServer", () => {
  it("a changed answer doesn't change what's stored, and a refused call changes nothing", () => {
    const server = new FakeBillsServer();
    const get = () => server.handle("GET", "/v1/bills/2026-12?today=2026-12-20")!.body as { cards: { name: string }[]; suggestions: unknown[] };
    server.handle("POST", "/v1/bills/2026-12/types", { createId: "a", kind: "withholding", name: "Mortgage", amountCents: 100 });
    get().cards[0]!.name = "Changed";
    get().suggestions.length = 0;
    const before = get();
    expect(before.cards[0]!.name).toBe("Mortgage");
    expect(before.suggestions).toHaveLength(8);
    // The label would be made before the name is refused.
    const id = (before.cards[0] as unknown as { typeId: string }).typeId;
    expect(server.handle("PATCH", `/v1/bill-types/${id}`, { newLabelName: "New" })).toMatchObject({ status: 400 });
    expect(server.labels).toEqual([]);
    expect(get()).toEqual(before);
  });

  it("a date that's missing, impossible or more than 2 days off isn't trusted; other paths aren't its own", () => {
    const server = new FakeBillsServer({ date: "2026-12-31" });
    const offers = (month: string, today: string) => (server.handle("GET", `/v1/bills/${month}${today}`)!.body as { suggestions: unknown[] }).suggestions.length;
    // January 2: the next month's suggestions reach February.
    expect(offers("2027-02", "?today=2027-01-02")).toBe(8);
    for (const today of ["", "?today=2027-01-03", "?today=2027-01-99", "?today=soon"]) expect(offers("2027-02", today), today).toBe(0);
    expect(server.handle("GET", "/v1/labels")).toBeNull();
    expect(server.handle("DELETE", "/v1/bill-types/x")).toBeNull();
  });
});
