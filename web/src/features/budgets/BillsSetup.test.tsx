import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, fireEvent, render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import createClient from "openapi-fetch";
import { StrictMode, type ReactNode } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { Api, ApiPaths } from "@/api/client";
import { BILLS_GUIDE } from "@/display";
import { ToastProvider } from "@/ui";
import { FakeBillsServer, type FakeBillsStart, type FakeReply } from "../../../test/fakes/billsServer";
import { ALL_HIDDEN, CHAINED_BILLS, FIRST_VISIT, SOME_BILLS } from "../../../test/fakes/billsStarts";
import { Bills } from "./Bills";

/**
 * Setting up Budgets › Bills (design/bills-setup/plan.md §9 "Apps", edit-mode.md §8) on the fake server, with calls held
 * or failed: edit mode, suggestions, adding and what its sheet does meanwhile, remove and Undo, labels, the walkthrough,
 * and where the page scrolls and focus goes.
 */

const holder = vi.hoisted(() => ({ api: null as unknown as Api }));
vi.mock("@/auth/SessionProvider", () => ({ useApi: () => holder.api }));

const BOOM: FakeReply = { status: 500, body: { code: "internal", message: "boom", field: null } };
const FAILED = "Something went wrong. Try again.";
const ADD = /^POST \/v1\/bills\/2026-\d\d\/types$/;
const idle = async () => {
  for (let i = 0; i < 6; i++) await new Promise((r) => setTimeout(r, 0));
};
const settle = () => act(idle);

type Me = { seenGuides: string[] | null };

async function setup(start: FakeBillsStart, o: { month?: string; today?: string; me?: Me; strict?: boolean; fail?: [RegExp, FakeReply] } = {}) {
  vi.setSystemTime(new Date(`${o.today ?? "2026-11-28"}T12:00:00`));
  const server = new FakeBillsServer({ ...start, date: o.today ?? "2026-11-28" });
  const me = o.me ?? { seenGuides: ["bills"] };
  const hooks: { on: RegExp; run: (answer: () => FakeReply) => Promise<FakeReply> }[] = [];
  if (o.fail) hooks.push({ on: o.fail[0], run: async () => o.fail![1] });
  const requests: { call: string; body: Record<string, unknown> }[] = [];
  holder.api = createClient<ApiPaths>({
    baseUrl: "http://api.test",
    Request: class extends Request {
      constructor(input: RequestInfo | URL, init?: RequestInit) {
        super(input, { ...init, signal: undefined });
      }
    },
    fetch: async (req) => {
      const url = new URL(req.url);
      const text = await req.text();
      const body = text ? JSON.parse(text) : {};
      const call = `${req.method} ${url.pathname}`;
      requests.push({ call, body });
      const answer = (): FakeReply => {
        if (call === "GET /v1/me") return { status: 200, body: { id: "u", ...me } };
        if (call === "PUT /v1/me/guides/bills") return { status: 204, body: null };
        if (call === "GET /v1/labels") return { status: 200, body: server.labels };
        return server.handle(req.method, url.pathname + url.search, body) ?? { status: 404, body: { code: "not_found", message: "Not found", field: null } };
      };
      const i = hooks.findIndex((h) => h.on.test(call));
      const reply = i < 0 ? answer() : await hooks.splice(i, 1)[0]!.run(answer);
      return new Response(reply.body === null ? null : JSON.stringify(reply.body), { status: reply.status, headers: { "content-type": "application/json", ...(reply.body === null ? { "content-length": "0" } : {}) } });
    },
  });
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: Infinity } } });
  const page = (month: string | null): ReactNode => {
    const content = (
      <QueryClientProvider client={qc}>
        <ToastProvider>
          <button type="button">Elsewhere</button>
          {month ? <Bills month={month} /> : null}
        </ToastProvider>
      </QueryClientProvider>
    );
    return o.strict ? <StrictMode>{content}</StrictMode> : content;
  };
  const view = render(page(o.month ?? "2026-11"));
  await settle();
  return {
    server, requests, qc, user: userEvent.setup(),
    /** Another month, or null: away from Bills. */
    show: async (month: string | null) => {
      view.rerender(page(month));
      await settle();
    },
    count: (call: RegExp | string) => requests.filter((r) => (typeof call === "string" ? r.call === call : call.test(r.call))).length,
    bodies: (call: RegExp) => requests.filter((r) => call.test(r.call)).map((r) => r.body),
    /** Holds the next such call until released; it's answered then, or fails with [reply]. */
    hold(on: RegExp, reply?: FakeReply) {
      let release = () => {};
      const gate = new Promise<void>((resolve) => (release = resolve));
      hooks.push({ on, run: async (answer) => (await gate, reply ?? answer()) });
      return () => act(async () => (release(), await idle()));
    },
    fail: (on: RegExp, reply: FakeReply = BOOM) => void hooks.push({ on, run: async () => reply }),
  };
}

const scrolled = vi.fn();
beforeEach(() => {
  vi.useFakeTimers({ toFake: ["Date"] });
  vi.stubGlobal("ResizeObserver", class { observe() {} unobserve() {} disconnect() {} });
  scrolled.mockClear();
  Element.prototype.scrollIntoView = function (this: Element, arg) {
    scrolled(this.getAttribute("aria-label"), arg);
  };
});
afterEach(() => vi.useRealTimers());

const button = (name: string | RegExp) => screen.getByRole("button", { name });
const noButton = (name: string | RegExp) => expect(screen.queryByRole("button", { name })).toBeNull();
const dialog = (name: string) => screen.getByRole("dialog", { name });
const noDialog = () => expect(screen.queryByRole("dialog")).toBeNull();
const suggested = () => screen.queryAllByRole("button", { name: /^Hide .* suggestion$/ }).map((b) => b.getAttribute("aria-label")!.slice(5, -11));
const cards = (section: RegExp) => within(screen.getByRole("region", { name: section })).queryAllByRole("button", { name: /, / }).map((b) => b.getAttribute("aria-label"));

describe("edit mode", () => {
  it("cards only until Edit; its tools sit between the header and the cards; focus stays on the button, and it's announced", async () => {
    const { user } = await setup(SOME_BILLS);
    expect(suggested()).toEqual([]);
    noButton("Add a bill");
    noButton("Add withholding");
    await user.click(button("Edit bills"));
    expect(button("Done editing bills")).toHaveFocus();
    expect(screen.getByText("Editing bills")).toBeInTheDocument();
    expect(suggested()).toEqual(["Water/Sewer", "Internet", "TV", "Trash", "Insurance"]);
    expect(screen.getByText("Tap a card to rename or remove it.")).toBeInTheDocument();
    expect(button("Add a bill").compareDocumentPosition(button(/^Phone, /)) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
    // Both sections can be open.
    await user.click(button("Edit withholding"));
    expect(button("Add withholding")).toBeInTheDocument();
    expect(suggested()).toHaveLength(5);
    await user.click(button("Done editing bills"));
    expect(button("Edit bills")).toHaveFocus();
    expect(screen.getByText("Finished editing bills")).toBeInTheDocument();
    expect(suggested()).toEqual([]);
    expect(button("Add withholding")).toBeInTheDocument();
  });

  it("without cards the tools show, with no Edit button; the first card appears with Done", async () => {
    const { user } = await setup(FIRST_VISIT);
    expect(suggested()).toHaveLength(8);
    expect(screen.getByText("Money you set aside, like a mortgage or a minimum balance.")).toBeInTheDocument();
    noButton(/^Edit/);
    await user.click(button("Add Gas"));
    await user.click(button("Not now"));
    await settle();
    expect(button("Done editing bills")).toBeInTheDocument();
    expect(suggested()).toHaveLength(7);
  });

  it("another month, leaving Bills and locking end it; a sheet and a refetch don't", async () => {
    const t = await setup(SOME_BILLS, { month: "2026-10" });
    await t.user.click(button("Unlock October 2026"));
    await t.user.click(button("Edit bills"));
    await t.user.click(button("Lock October 2026"));
    await t.user.click(button("Unlock October 2026"));
    expect(button("Edit bills")).toBeInTheDocument();
    await t.show("2026-11");
    await t.user.click(button("Edit bills"));
    await t.user.click(button("About bill cards"));
    await t.user.keyboard("{Escape}");
    await act(async () => (await t.qc.invalidateQueries({ queryKey: ["bills"] }), await idle()));
    expect(button("Done editing bills")).toBeInTheDocument();
    await t.show("2026-12");
    expect(button("Edit bills")).toBeInTheDocument();
    await t.show("2026-11");
    expect(button("Edit bills")).toBeInTheDocument();
    await t.user.click(button("Edit bills"));
    await t.show(null);
    await t.show("2026-11");
    expect(button("Edit bills")).toBeInTheDocument();
  });

  it("while another month loads, the last one can't be changed", async () => {
    const t = await setup(SOME_BILLS);
    const release = t.hold(/GET \/v1\/bills\/2026-12$/);
    await t.show("2026-12");
    expect(button(/^Phone, /).closest("[inert]")).not.toBeNull();
    await release();
    expect(button(/^Phone, /).closest("[inert]")).toBeNull();
  });

  it("a failed first load has no headers or tools; a failed refresh keeps the cards and the mode", async () => {
    const first = await setup(SOME_BILLS, { fail: [/GET \/v1\/bills\//, BOOM] });
    expect(screen.queryByRole("heading", { name: /^(Bills|Withholding)/ })).toBeNull();
    await first.user.click(button("Try again"));
    await settle();
    await first.user.click(button("Edit bills"));
    first.fail(/GET \/v1\/bills\//);
    await act(async () => (await first.qc.invalidateQueries({ queryKey: ["bills"] }), await idle()));
    expect(screen.getByText("Couldn't load. Try again.")).toBeInTheDocument();
    expect(button("Done editing bills")).toBeInTheDocument();
    expect(suggested()).toHaveLength(5);
  });

  it("a locked past month has only its cards; a past month without cards says so", async () => {
    const t = await setup(SOME_BILLS, { month: "2026-10" });
    noButton(/^(Edit|Done|Add)/);
    // Cable is on this month: it was removed from November on, so its sheet can't change it.
    await t.user.click(button(/^Cable, /));
    expect(within(dialog("Cable")).getByText("On your bills until November 2026")).toBeInTheDocument();
    noButton(/^(Name|Label|Remove from)/);
    await t.user.keyboard("{Escape}");
    await t.user.click(button(/^Gas, /));
    expect(button(/^Name/)).toBeInTheDocument();
    noButton(/^Remove from/);
    expect(screen.queryByRole("textbox")).toBeNull();
    await t.user.keyboard("{Escape}");
    await t.show("2026-09");
    expect(screen.getByRole("heading", { name: /^Bills/ })).toBeInTheDocument();
    await t.show("2025-03");
    expect(screen.getByRole("heading", { name: "No bills in March 2025" })).toBeInTheDocument();
    expect(screen.getByText("Nothing was tracked that month.")).toBeInTheDocument();
    noButton("Add a bill");
    expect(screen.queryByRole("heading", { name: "Withholding" })).toBeNull();
    await t.user.click(button("Unlock March 2025"));
    expect(button("Add a bill")).toBeInTheDocument();
  });
});

describe("suggestions", () => {
  it("× hides one and focus goes to the next; Undo brings it back, and Bills is being edited again even after Done", async () => {
    const t = await setup(SOME_BILLS);
    await t.user.click(button("Edit bills"));
    await t.user.click(button("Hide TV suggestion"));
    expect(screen.getByText("TV suggestion hidden.")).toBeInTheDocument();
    expect(button("Hide Trash suggestion")).toHaveFocus();
    expect(t.bodies(/dismiss/)).toEqual([{ keys: ["tv"] }]);
    await t.user.click(button("Done editing bills"));
    await t.user.click(button("Undo"));
    await settle();
    expect(button("Done editing bills")).toBeInTheDocument();
    expect(suggested()).toEqual(["Water/Sewer", "Internet", "TV", "Trash", "Insurance"]);
    await t.user.click(button("Hide Insurance suggestion"));
    expect(button("Add a bill")).toHaveFocus();
  });

  it("Hide all, with cards and without; Show suggestions brings them back and focus goes to their heading", async () => {
    const t = await setup(SOME_BILLS);
    await t.user.click(button("Edit bills"));
    await t.user.click(button("Hide all suggestions"));
    expect(screen.getByText("Suggestions hidden.")).toBeInTheDocument();
    expect(suggested()).toEqual([]);
    expect(button("Add a bill")).toHaveFocus();
    await t.user.click(button("Show suggestions"));
    await settle();
    expect(suggested()).toHaveLength(5);
    expect(screen.getByRole("heading", { name: "Suggested" })).toHaveFocus();
    noButton("Show suggestions");
  });

  it("without cards, Hide all leaves the empty state with its two buttons", async () => {
    const t = await setup(FIRST_VISIT);
    await t.user.click(button("Hide all suggestions"));
    expect(screen.getByRole("heading", { name: "No bills yet" })).toBeInTheDocument();
    expect(button("Add a bill")).toHaveFocus();
    await t.user.click(button("Show suggestions"));
    await settle();
    expect(suggested()).toHaveLength(8);
  });

  it("the hint offers Show suggestions whatever the mode, and starts editing", async () => {
    const t = await setup({ ...SOME_BILLS, hidden: ["tv"] });
    await t.user.click(button("About bill cards"));
    await t.user.click(within(dialog("Bill cards")).getByRole("button", { name: "Show suggestions" }));
    await settle();
    noDialog();
    expect(button("Done editing bills")).toBeInTheDocument();
    expect(suggested()).toContain("TV");
    expect(screen.getByRole("heading", { name: "Suggested" })).toHaveFocus();
  });

  it("a failed hide or show goes back with the save's message, and Bills stays open with its button", async () => {
    const t = await setup({ ...SOME_BILLS, hidden: ["water", "internet", "tv", "trash", "insurance"] });
    await t.user.click(button("Edit bills"));
    t.fail(/restore/);
    await t.user.click(button("Show suggestions"));
    await settle();
    expect(screen.getByText(FAILED)).toBeInTheDocument();
    expect(button("Show suggestions")).toBeInTheDocument();
    await t.user.click(button("Show suggestions"));
    await settle();
    t.fail(/dismiss/);
    await t.user.click(button("Hide all suggestions"));
    await settle();
    expect(suggested()).toHaveLength(5);
    expect(screen.getByText(FAILED)).toBeInTheDocument();
  });

  it("Undo of a hide from another month restores it there and doesn't start editing here", async () => {
    const t = await setup(SOME_BILLS);
    await t.user.click(button("Edit bills"));
    const release = t.hold(/dismiss/);
    await t.user.click(button("Hide all suggestions"));
    await t.show("2026-12");
    await release();
    await t.user.click(button("Undo"));
    await settle();
    expect(button("Edit bills")).toBeInTheDocument();
    await t.user.click(button("Edit bills"));
    expect(suggested()).toHaveLength(5);
  });

  it("Skip suggestions moves focus to Add a bill", async () => {
    const t = await setup(FIRST_VISIT);
    await t.user.click(screen.getByRole("link", { name: "Skip suggestions" }));
    expect(button("Add a bill")).toHaveFocus();
  });
});

describe("adding a suggested bill", () => {
  it("the card and its sheet show at once, focus on the sheet's title; Create waits for the add and goes out with the saved id", async () => {
    const t = await setup(FIRST_VISIT);
    const release = t.hold(ADD);
    const add = button("Add Electricity");
    // A double tap.
    act(() => (add.click(), add.click()));
    const sheet = dialog("Electricity");
    expect(within(sheet).getByRole("heading", { name: "Electricity" })).toHaveFocus();
    expect(within(sheet).getByText("Added to your bills")).toBeInTheDocument();
    await t.user.click(within(sheet).getByRole("button", { name: 'Create "Bill: Electricity"' }));
    expect(within(sheet).getByRole("button", { name: "Creating…" })).toBeInTheDocument();
    expect(t.count(/chart|PATCH/)).toBe(0);
    await release();
    noDialog();
    expect(t.count(ADD)).toBe(1);
    expect(t.requests.find((r) => r.call.startsWith("PATCH"))).toMatchObject({ call: "PATCH /v1/bill-types/new-1", body: { newLabelName: "Bill: Electricity", month: "2026-11" } });
    expect(screen.getByText('Electricity added. Now put "Bill: Electricity" on its transactions.')).toBeInTheDocument();
    expect(cards(/^Bills/)).toEqual(["Electricity, Nothing posted, no amount this month"]);
    expect(button(/^Electricity, /)).toHaveFocus();
    expect(scrolled).toHaveBeenCalledTimes(1);
    // Later refetches, renames and closings don't scroll again.
    await t.user.click(button(/^Electricity, /));
    await settle();
    await t.user.keyboard("{Escape}");
    expect(scrolled).toHaveBeenCalledTimes(1);
  });

  it("closed while the add is pending: the page goes to the pending card, once, and focus stays on it when it's saved", async () => {
    const t = await setup(SOME_BILLS);
    await t.user.click(button("Edit bills"));
    const release = t.hold(ADD);
    await t.user.click(button("Add TV"));
    await t.user.click(button("Not now"));
    await settle();
    const card = button("TV, No label yet, no amount this month");
    expect(card).toHaveFocus();
    expect(scrolled).toHaveBeenCalledWith("TV, No label yet, no amount this month", { block: "nearest", behavior: "smooth" });
    await release();
    expect(button("TV, No label yet, no amount this month")).toBe(card);
    expect(card).toHaveFocus();
    expect(scrolled).toHaveBeenCalledTimes(1);
  });

  it("fails with its sheet open: the sheet closes, the suggestion is back with focus on its Add, and the message shows once", async () => {
    const t = await setup(FIRST_VISIT);
    const release = t.hold(ADD, BOOM);
    await t.user.click(button("Add Gas"));
    await t.user.click(button('Create "Bill: Gas"'));
    await release();
    noDialog();
    expect(screen.getByText(FAILED)).toBeInTheDocument();
    expect(suggested()).toHaveLength(8);
    noButton(/^(Edit|Done)/);
    expect(button("Add Gas")).toHaveFocus();
    expect(scrolled).not.toHaveBeenCalled();
    expect(t.count(/PATCH/)).toBe(0);
  });

  it("fails after its sheet closed: focus goes from the card to the suggestion, unless it's somewhere else by then", async () => {
    const t = await setup(SOME_BILLS);
    await t.user.click(button("Edit bills"));
    for (const elsewhere of [false, true]) {
      const release = t.hold(ADD, BOOM);
      await t.user.click(button("Add TV"));
      await t.user.click(button("Not now"));
      await settle();
      if (elsewhere) button("Elsewhere").focus();
      await release();
      expect(button(elsewhere ? "Elsewhere" : "Add TV")).toHaveFocus();
      expect(button("Done editing bills")).toBeInTheDocument();
    }
  });

  it("someone in the family added it already: the server's words, their card, and focus on Add a bill", async () => {
    const t = await setup(SOME_BILLS);
    await t.user.click(button("Edit bills"));
    t.server.handle("POST", "/v1/bills/2026-11/types", { createId: "k", kind: "bill", name: "TV" });
    await t.user.click(button("Add TV"));
    await settle();
    expect(screen.getByText("You already have a card called TV.")).toBeInTheDocument();
    expect(cards(/^Bills/).filter((c) => c!.startsWith("TV"))).toHaveLength(1);
    expect(button("Add a bill")).toHaveFocus();
  });

  it("a month change while it's pending closes the sheet and doesn't scroll or start editing there", async () => {
    const t = await setup(SOME_BILLS);
    await t.user.click(button("Edit bills"));
    const release = t.hold(ADD);
    await t.user.click(button("Add TV"));
    await t.show("2026-12");
    noDialog();
    await release();
    noDialog();
    expect(button("Edit bills")).toBeInTheDocument();
    expect(button(/^TV, /)).toBeInTheDocument();
    expect(scrolled).not.toHaveBeenCalled();
  });

  it("the label step fails: the card stays, the sheet stays open and can try again", async () => {
    const t = await setup(FIRST_VISIT);
    await t.user.click(button("Add Gas"));
    await settle();
    t.fail(/PATCH/);
    await t.user.click(screen.getByRole("radio", { name: "Car" }));
    await settle();
    expect(screen.getByText(FAILED)).toBeInTheDocument();
    await t.user.click(within(dialog("Gas")).getByRole("radio", { name: "Utilities" }));
    await settle();
    noDialog();
    expect(screen.getByText('Gas now fills in from "Utilities".')).toBeInTheDocument();
  });

  it("a label in use can't be picked; an old card's label says so, and the toast says from when it counts", async () => {
    const t = await setup(SOME_BILLS);
    await t.user.click(button("Edit bills"));
    await t.user.click(button("Add TV"));
    await settle();
    const sheet = within(dialog("TV"));
    const taken = sheet.getByRole("radio", { name: "Bill: Phone, in use, fills in Phone" });
    expect(taken).toHaveAttribute("aria-disabled", "true");
    fireEvent.click(taken);
    expect(t.count(/PATCH/)).toBe(0);
    await t.user.click(sheet.getByRole("radio", { name: "Bill: Cable, From your old Cable card. TV's chart will show its past amounts." }));
    await settle();
    expect(screen.getByText('TV fills in from "Bill: Cable", starting November 2026.')).toBeInTheDocument();
    await t.user.click(button(/^TV, /));
    await settle();
    expect(screen.getByText("Includes earlier amounts from Cable.")).toBeInTheDocument();
    expect(button("Oct 2026, $89.00, Metro Media, last month from Cable")).toBeInTheDocument();
    expect(screen.getByTestId("card-dividers").children).toHaveLength(1);
  });

  it("New label… is filled in, and saves from there", async () => {
    const t = await setup(FIRST_VISIT);
    await t.user.click(button("Add Trash"));
    await t.user.click(screen.getByRole("radio", { name: "New label…" }));
    const field = within(dialog("New label")).getByRole("textbox", { name: "Label name" });
    expect(field).toHaveValue("Bill: Trash");
    await t.user.clear(field);
    await t.user.type(field, "Garbage{Enter}");
    await settle();
    noDialog();
    expect(screen.getByText('Trash added. Now put "Garbage" on its transactions.')).toBeInTheDocument();
    expect(button(/^Trash, /)).toHaveFocus();
  });
});

describe("adding by name", () => {
  it("a bill: the name is checked, the server's words go under the field, then it's the setup sheet", async () => {
    const t = await setup(SOME_BILLS);
    await t.user.click(button("Edit bills"));
    await t.user.click(button("Add a bill"));
    const field = screen.getByRole("textbox", { name: "Bill name" });
    expect(field).toHaveFocus();
    await t.user.type(field, "{Enter}");
    expect(screen.getByText("Enter a name, up to 60 characters.")).toBeInTheDocument();
    await t.user.type(field, "gas{Enter}");
    await settle();
    expect(screen.getByText("You already have a card called Gas.")).toBeInTheDocument();
    await t.user.clear(field);
    await t.user.type(field, "Lawn  care{Enter}");
    await settle();
    expect(within(dialog("Lawn care")).getByRole("heading", { name: "Lawn care" })).toHaveFocus();
    await t.user.click(button("Not now"));
    await settle();
    expect(button(/^Lawn care, /)).toHaveFocus();
    expect(scrolled).toHaveBeenCalledTimes(1);
    expect(button("Done editing bills")).toBeInTheDocument();
  });

  it("the first bill: a failure leaves the form open with the text, and the tools behind it", async () => {
    const t = await setup(FIRST_VISIT);
    await t.user.click(button("Add a bill"));
    t.fail(ADD);
    await t.user.type(screen.getByRole("textbox", { name: "Bill name" }), "Gym{Enter}");
    await settle();
    expect(screen.getByText(FAILED)).toBeInTheDocument();
    expect(screen.getByRole("textbox", { name: "Bill name" })).toHaveValue("Gym");
    await t.user.keyboard("{Escape}");
    await settle();
    expect(suggested()).toHaveLength(8);
    expect(button("Add a bill")).toHaveFocus();
    expect(scrolled).not.toHaveBeenCalled();
  });

  it("cancelled before Save changes nothing; closed while saving, the section stays on and nothing scrolls", async () => {
    const t = await setup(SOME_BILLS);
    await t.user.click(button("Edit withholding"));
    await t.user.click(button("Add withholding"));
    await t.user.keyboard("{Escape}");
    await settle();
    expect(button("Add withholding")).toHaveFocus();
    const release = t.hold(ADD);
    await t.user.click(button("Add withholding"));
    // Enter goes on to the amount while there is none.
    await t.user.type(screen.getByRole("textbox", { name: "Name" }), "Taxes{Enter}");
    const amount = screen.getByRole("textbox", { name: "Amount for November 2026" });
    expect(amount).toHaveFocus();
    await t.user.type(amount, "x");
    // user-event doesn't submit from Enter when the form's button is outside it (e2e checks that).
    const save = () => t.user.click(within(dialog("Add withholding")).getByRole("button", { name: "Add" }));
    await save();
    expect(screen.getByText("Enter an amount, like 835.19")).toBeInTheDocument();
    await t.user.clear(amount);
    await t.user.type(amount, "0");
    await save();
    await t.user.keyboard("{Escape}");
    await release();
    expect(cards(/^Withholding/)).toContain("Taxes, $0.00");
    expect(button("Done editing withholding")).toBeInTheDocument();
    expect(scrolled).not.toHaveBeenCalled();
  });

  it("withholding: its form closes and the page goes to the card", async () => {
    const t = await setup(FIRST_VISIT);
    await t.user.click(button("Add withholding"));
    await t.user.type(screen.getByRole("textbox", { name: "Name" }), "Mortgage");
    await t.user.type(screen.getByRole("textbox", { name: "Amount for November 2026" }), "850");
    await t.user.click(button("Add"));
    await settle();
    noDialog();
    expect(t.bodies(ADD)).toMatchObject([{ kind: "withholding", name: "Mortgage", amountCents: 85000 }]);
    expect(button("Mortgage, $850.00")).toHaveFocus();
    expect(scrolled).toHaveBeenCalledTimes(1);
  });

  it("an old import that still has its label opens as a card, not as setup", async () => {
    const old = { id: "old", name: "Gym", kind: "bill" as const, position: 9, labelId: "label-car", labelFrom: null, startMonth: null, endMonth: null };
    const t = await setup({ ...FIRST_VISIT, cards: [old] });
    await t.user.click(button("Add a bill"));
    await t.user.type(screen.getByRole("textbox", { name: "Bill name" }), "Gym{Enter}");
    await settle();
    expect(within(dialog("Gym")).getByRole("button", { name: /^Label/ })).toBeInTheDocument();
    noButton("Not now");
  });
});

describe("the card's sheet", () => {
  it("rename: checked, the server's words under the field, then the card and the open sheet have the new name", async () => {
    const t = await setup(SOME_BILLS);
    await t.user.click(button(/^Gas, /));
    await settle();
    await t.user.click(button(/^Name/));
    const field = within(dialog("Rename Gas")).getByRole("textbox", { name: "Name" });
    await t.user.clear(field);
    await t.user.type(field, "Phone{Enter}");
    await settle();
    expect(screen.getByText("You already have a card called Phone.")).toBeInTheDocument();
    await t.user.clear(field);
    await t.user.type(field, "Propane{Enter}");
    await settle();
    expect(within(dialog("Propane")).getByRole("button", { name: /^Name/ })).toHaveFocus();
    expect(t.bodies(/PATCH/).at(-1)).toEqual({ name: "Propane", month: "2026-11" });
    await t.user.keyboard("{Escape}");
    await settle();
    expect(button(/^Propane, /)).toHaveFocus();
    expect(scrolled).not.toHaveBeenCalled();
  });

  it("remove: gone at once with focus on the next card, and Undo puts it back", async () => {
    const t = await setup(SOME_BILLS);
    await t.user.click(button(/^Electricity, /));
    await settle();
    await t.user.click(button(/^Remove from November 2026 on/));
    await settle();
    noDialog();
    expect(screen.getByText("Electricity removed from November 2026 on.")).toBeInTheDocument();
    expect(cards(/^Bills/)).toHaveLength(2);
    expect(button(/^Gas, /)).toHaveFocus();
    await t.user.click(button("Undo"));
    await settle();
    expect(cards(/^Bills/)[1]).toBe("Electricity, Nothing posted, no amount this month");
    expect(button("Edit bills")).toBeInTheDocument();
    expect(scrolled).not.toHaveBeenCalled();
  });

  it("the last card removed: the tools show; a refused Undo says why; a failed remove puts it back", async () => {
    const t = await setup({ ...SOME_BILLS, cards: SOME_BILLS.cards!.filter((c) => c.id === "gas") });
    t.fail(/remove$/);
    await t.user.click(button(/^Gas, /));
    await settle();
    await t.user.click(button(/^Remove from/));
    await settle();
    expect(screen.getByText(FAILED)).toBeInTheDocument();
    await t.user.click(button(/^Gas, /));
    await settle();
    await t.user.click(button(/^Remove from/));
    await settle();
    expect(suggested()).toHaveLength(8);
    expect(button("Add a bill")).toHaveFocus();
    t.server.handle("POST", "/v1/bills/2026-11/types", { createId: "k", kind: "bill", name: "Gas" });
    await t.user.click(button("Undo"));
    await settle();
    expect(screen.getByText("Can't undo. Gas is on your bills again.")).toBeInTheDocument();
  });

  it("the label list sends the month on screen, for next month too; None clears it", async () => {
    const t = await setup(SOME_BILLS, { month: "2026-12" });
    await t.user.click(button(/^Electricity, /));
    await settle();
    await t.user.click(button(/^Label/));
    const list = within(dialog("Label for Electricity"));
    expect(list.getByText("Changing the label changes earlier months too.")).toBeInTheDocument();
    // Its own label is first after None, the ones in use are last.
    expect(list.getAllByRole("radio").map((r) => r.getAttribute("aria-label") ?? r.textContent)).toEqual([
      "None", "Bill: Electricity", "Bill: Cable, From your old Cable card. Electricity's chart will show its past amounts.", "Car", "Kids", "Utilities", "Bill: Phone, in use, fills in Phone", "New label…",
    ]);
    await t.user.click(list.getByRole("radio", { name: "None" }));
    await settle();
    expect(t.bodies(/PATCH/)).toEqual([{ clearLabel: true, month: "2026-12" }]);
    expect(within(dialog("Electricity")).getByRole("button", { name: /^Label/ })).toHaveFocus();
    await t.user.click(button(/^Label/));
    await t.user.click(button('Use "Bill: Electricity"'));
    await settle();
    expect(screen.getByText('Electricity now fills in from "Bill: Electricity".')).toBeInTheDocument();
  });

  it("an amount typed while the last one saves stays in the open sheet", async () => {
    const t = await setup(SOME_BILLS);
    await t.user.click(button(/^Gas, /));
    const field = screen.getByRole("textbox", { name: "Amount for November 2026" });
    const release = t.hold(/^PUT .*types\/gas$/);
    await t.user.type(field, "40{Enter}");
    await t.user.type(field, "1");
    await release();
    expect(field).toHaveValue("401");
    expect(dialog("Gas")).toBeInTheDocument();
    await t.user.click(button("Save"));
    await settle();
    noDialog();
    expect(button("Gas, Not posted yet, $401.00")).toBeInTheDocument();
  });

  it("a chain of old cards: both lines, a divider at each change, and an old card says where its label went", async () => {
    const t = await setup(CHAINED_BILLS);
    await t.user.click(button(/^TV, /));
    await settle();
    expect(screen.getByText("Includes earlier amounts from Satellite and Cable.")).toBeInTheDocument();
    expect(screen.getByTestId("card-dividers").children).toHaveLength(2);
    await t.user.keyboard("{Escape}");
    await t.show("2026-10");
    await t.user.click(button(/^Cable, /));
    await settle();
    expect(screen.getByText("Continues on TV from November 2026.")).toBeInTheDocument();
  });

  it("no amounts in 12 months: words instead of an empty chart", async () => {
    const t = await setup(SOME_BILLS);
    await t.user.click(button(/^Gas, /));
    await settle();
    expect(screen.getByText("No amounts yet")).toBeInTheDocument();
    expect(screen.queryByRole("group", { name: /last 12 months/ })).toBeNull();
  });
});

describe("Balance before", () => {
  it("what's typed while it saves stays, and leaving the field after Enter doesn't save twice", async () => {
    const t = await setup(SOME_BILLS);
    const field = screen.getByRole("textbox", { name: "Balance before" });
    const release = t.hold(/balance$/);
    await t.user.clear(field);
    await t.user.type(field, "50{Enter}");
    await t.user.tab();
    await settle();
    expect(t.count(/balance$/)).toBe(1);
    await t.user.type(field, "0");
    await release();
    expect(field).toHaveValue("500");
    await t.user.tab();
    await settle();
    expect(t.bodies(/balance$/)).toEqual([{ balanceBeforeCents: 5000 }, { balanceBeforeCents: 50000 }]);
    expect(field).toHaveValue("500");
  });

  it("a failed save keeps the text, also after leaving the field", async () => {
    const t = await setup(SOME_BILLS);
    const field = screen.getByRole("textbox", { name: "Balance before" });
    const release = t.hold(/balance$/, BOOM);
    await t.user.clear(field);
    await t.user.type(field, "50{Enter}");
    await t.user.tab();
    await release();
    expect(field).toHaveValue("50");
    expect(screen.getByText(FAILED)).toBeInTheDocument();
  });
});

describe("the walkthrough", () => {
  const unseen = () => ({ seenGuides: [] as string[] });
  const later = () => act(() => new Promise((r) => setTimeout(r, 320)));
  const title = (i: number) => screen.queryByRole("heading", { name: BILLS_GUIDE[i]!.title });

  it("opens by itself once; Next and Back move one page, a double click doesn't skip; Got it marks it seen", async () => {
    const t = await setup(FIRST_VISIT, { me: unseen(), strict: true });
    const guide = within(dialog("How to use Bills"));
    expect(guide.getByText("1 of 4")).toBeInTheDocument();
    expect(title(0)).toBeInTheDocument();
    noButton("Back");
    await t.user.dblClick(button("Next"));
    expect(title(1)).toBeInTheDocument();
    expect(title(0)).toBeNull();
    expect(button("Next")).toHaveFocus();
    await t.user.click(button("Back"));
    expect(title(0)).toBeInTheDocument();
    expect(button("Next")).toHaveFocus();
    for (let i = 1; i < 4; i++) {
      await later();
      await t.user.click(button("Next"));
      expect(title(i)).toBeInTheDocument();
    }
    expect(guide.getByText("4 of 4")).toBeInTheDocument();
    await later();
    await t.user.click(button("Got it"));
    await settle();
    noDialog();
    expect(t.count("PUT /v1/me/guides/bills")).toBe(1);
    await act(async () => (await t.qc.invalidateQueries(), await idle()));
    noDialog();
  });

  it.each(["{Escape}", "Close"])("leaving with %s from the first page marks it seen", async (how) => {
    const t = await setup(FIRST_VISIT, { me: unseen() });
    await (how === "Close" ? t.user.click(button("Close")) : t.user.keyboard(how));
    await settle();
    noDialog();
    expect(t.count("PUT /v1/me/guides/bills")).toBe(1);
  });

  it.each([["seen", { seenGuides: ["bills"] }], ["an older server", { seenGuides: null }]])("doesn't open: %s", async (_, me) => {
    await setup(FIRST_VISIT, { me });
    noDialog();
  });

  it("not over a load error; a month that loads later opens it", async () => {
    const t = await setup(FIRST_VISIT, { me: unseen(), fail: [/GET \/v1\/bills\//, BOOM] });
    noDialog();
    await t.user.click(button("Try again"));
    await settle();
    expect(dialog("How to use Bills")).toBeInTheDocument();
  });

  it("from the hint it takes the hint's place, starts at page 1, saves nothing, and focus goes back to the hint's button", async () => {
    const t = await setup(ALL_HIDDEN);
    await t.user.click(button("About bill cards"));
    await t.user.click(within(dialog("Bill cards")).getByRole("button", { name: "How to use Bills" }));
    expect(screen.getAllByRole("dialog")).toHaveLength(1);
    expect(title(0)).toBeInTheDocument();
    await t.user.keyboard("{Escape}");
    await settle();
    expect(button("About bill cards")).toHaveFocus();
    expect(t.count("PUT /v1/me/guides/bills")).toBe(0);
  });
});

it.each([["About withholding", "Withholding"], ["About balance before", "Balance before"]])("%s", async (name, title) => {
  const t = await setup(SOME_BILLS);
  await t.user.click(button(name));
  expect(dialog(title)).toBeInTheDocument();
  await t.user.keyboard("{Escape}");
  await settle();
  expect(button(name)).toHaveFocus();
});
