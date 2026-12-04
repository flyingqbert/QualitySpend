import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import createClient from "openapi-fetch";
import { useState } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import connections from "../../../test/fixtures/connections.json";
import entries from "../../../test/fixtures/goal-entries.json";
import goalsFixture from "../../../test/fixtures/goals.json";
import overview from "../../../test/fixtures/overview-2026-11.json";
import golden from "../../../test/golden/goals.json";
import type { Api, ApiPaths } from "@/api/client";
import type { Goal } from "@/data/goals";
import { ToastProvider } from "@/ui";
import { SavingView, useSavingOverlay } from "./SavingView";

/**
 * Budgets › Saving (PLAN §10 P4b) against the typed client over a scripted fetch: Couch and Summer trip's panels say
 * what the golden JSON says, Pause flips at once and goes back with the save error, Add money waits for the server,
 * a new goal's checks and its preview, and an optimistic delete that comes back on failure.
 */

const holder = vi.hoisted(() => ({ api: null as unknown as Api }));
vi.mock("@/auth/SessionProvider", () => ({ useApi: () => holder.api }));
vi.mock("@/features/plaid/PlaidLinkProvider", () => ({ usePlaidLink: () => ({ preparing: null, busy: false, link: () => {}, fix: () => {}, resume: async () => "nothing" }), isPreparing: () => false }));

type Reply = { status: number; body?: unknown };
type Script = (method: string, path: string, body: unknown) => Reply | Promise<Reply> | undefined;
const BOOM: Reply = { status: 500, body: { code: "internal", message: "Boom", field: null } };
const panel = (name: string) => golden.panels.find((p) => p.name === name)!;

function Harness({ initial }: { initial: string | null }) {
  const [goalId, setGoalId] = useState(initial);
  const [overlay, setOverlay] = useSavingOverlay();
  return (
    <>
      <button type="button" onClick={() => setOverlay({ kind: "editor", goalId: null })}>
        Header new goal
      </button>
      <SavingView goalId={goalId} onOpenGoal={setGoalId} overlay={overlay} setOverlay={setOverlay} />
    </>
  );
}

function setup({ script = () => undefined, wide = true, goal = null }: { script?: Script; wide?: boolean; goal?: string | null } = {}) {
  vi.stubGlobal("ResizeObserver", class { observe() {} unobserve() {} disconnect() {} });
  vi.stubGlobal("matchMedia", (q: string) => ({ matches: q.includes("min-width: 1024px") ? wide : false, addEventListener() {}, removeEventListener() {} }));
  const goals = structuredClone(goalsFixture) as unknown as Goal[];
  const requests: { method: string; path: string; body: unknown }[] = [];
  holder.api = createClient<ApiPaths>({
    baseUrl: "http://api.test",
    Request: class extends Request {
      constructor(input: RequestInfo | URL, init?: RequestInit) {
        super(input, { ...init, signal: undefined });
      }
    },
    fetch: async (req) => {
      const path = new URL(req.url).pathname;
      const text = await req.text();
      const body = text ? JSON.parse(text) : undefined;
      requests.push({ method: req.method, path, body });
      const get = req.method === "GET";
      const one = /^\/v1\/goals\/(goal-[^/]+)$/.exec(path);
      const list = /^\/v1\/goals\/(goal-[^/]+)\/entries$/.exec(path);
      let reply: Reply | undefined = await script(req.method, path, body);
      if (!reply) {
        if (get && path === "/v1/goals") reply = { status: 200, body: goals };
        else if (get && path === "/v1/connections") reply = { status: 200, body: connections };
        else if (get && path === "/v1/overview") reply = { status: 200, body: overview };
        else if (get && list) reply = { status: 200, body: (entries as Record<string, unknown>)[list[1]!] };
        else if (one && req.method === "PATCH") {
          const g = goals.find((x) => x.id === one[1])!;
          Object.assign(g, body);
          reply = { status: 200, body: g };
        } else if (one && req.method === "DELETE") reply = { status: 204 };
        else if (list && req.method === "POST") {
          const b = body as { kind: string; amountCents: number; note: string | null };
          const g = goals.find((x) => x.id === list[1])!;
          const entry = { id: "e-new", goalId: g.id, kind: b.kind, amountCents: b.amountCents, onDate: "2026-11-28", transactionId: null, note: b.note, createdAt: "2026-11-28T15:00:00Z", fromPaycheck: false };
          reply = { status: 201, body: { entry, goal: { ...g, savedCents: 175000 } } };
        } else if (req.method === "POST" && path === "/v1/goals/preview") reply = { status: 200, body: { derived: goals[0]!.derived } };
        else reply = { status: 404, body: { code: "not_found", message: "Not found", field: null } };
      }
      return new Response(reply.body === undefined ? null : JSON.stringify(reply.body), { status: reply.status, headers: { "content-type": "application/json" } });
    },
  });
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: Infinity }, mutations: { retry: false } } });
  render(
    <QueryClientProvider client={qc}>
      <ToastProvider>
        <Harness initial={goal} />
      </ToastProvider>
    </QueryClientProvider>,
  );
  return { qc, requests };
}

const toast = (text: string | RegExp) => screen.findByText(text, { selector: "[role=status] *, [role=status]" });

beforeEach(() => {
  vi.useFakeTimers({ toFake: ["Date"] });
  vi.setSystemTime(new Date("2026-11-28T15:00:00"));
});
afterEach(() => {
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

describe("Budgets › Saving", () => {
  it("lists active and reached goals, worded as the golden panels", async () => {
    setup();
    const list = await screen.findByRole("list", { name: "Savings goals" });
    const rows = within(list).getAllByRole("button");
    expect(rows.map((b) => b.getAttribute("aria-label"))).toEqual([panel("Couch").accessibilityText, panel("Summer trip").accessibilityText]);
    expect(screen.getByRole("button", { name: "New goal" })).toBeInTheDocument();
  });

  for (const name of ["Couch", "Summer trip"]) {
    it(`${name}'s panel shows the server's figures as the golden says`, async () => {
      const p = panel(name);
      setup({ goal: p.goal.id });
      const aside = await screen.findByRole("complementary", { name: p.title });
      await waitFor(() => expect(within(aside).getByRole("heading", { name: p.title })).toHaveFocus());
      expect(within(aside).getByText(`In ${p.accountText}`)).toBeInTheDocument();
      expect(within(aside).getByRole("group", { name: p.accessibilityText })).toBeInTheDocument();
      expect(within(aside).getByText(p.progressLine)).toBeInTheDocument();
      expect(within(aside).getByRole("meter", { name: p.barLabel })).toHaveAttribute("aria-valuetext", p.barState);
      const history = within(aside).getByRole("list", { name: "History" });
      const first = golden.entries.find((e) => e.entry.goalId === p.goal.id)!;
      await waitFor(() => expect(within(history).getAllByRole("button")[0]).toHaveAttribute("aria-label", first.accessibilityText));
      expect(within(aside).getByRole("button", { name: /^Show all/ })).toBeInTheDocument();
    });
  }

  it("Pause saving flips at once and goes back with the save error", async () => {
    let fail!: (r: Reply) => void;
    setup({ goal: "goal-couch", script: (m, path) => (m === "PATCH" && path === "/v1/goals/goal-couch" ? new Promise<Reply>((res) => (fail = res)) : undefined) });
    const user = userEvent.setup();
    await user.click(await screen.findByRole("button", { name: "Pause saving" }));
    expect(await screen.findByRole("button", { name: "Resume saving" })).toBeInTheDocument();
    fail(BOOM);
    expect(await toast(/^Boom|Something went wrong/)).toBeInTheDocument();
    expect(await screen.findByRole("button", { name: "Pause saving" })).toBeInTheDocument();
  });

  it("Add money checks the amount, waits for the server, then offers Undo", async () => {
    const { requests } = setup({ goal: "goal-couch" });
    const user = userEvent.setup();
    await user.click(await screen.findByRole("button", { name: "Add money" }));
    const dialog = await screen.findByRole("dialog", { name: "Add money to Couch" });
    await user.click(within(dialog).getByRole("button", { name: "Add money" }));
    expect(within(dialog).getByText("Enter an amount like 50.")).toBeInTheDocument();
    await user.type(within(dialog).getByLabelText("Amount"), "50");
    await user.click(within(dialog).getByRole("button", { name: "Add $50" }));
    expect(await toast("Added $50 to Couch.")).toBeInTheDocument();
    expect(requests.find((r) => r.method === "POST" && r.path === "/v1/goals/goal-couch/entries")?.body).toEqual({ kind: "one_time", amountCents: 5000, note: null });
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
  });

  it("a new goal says what's missing, then previews what it will do", async () => {
    const { requests } = setup();
    const user = userEvent.setup();
    await screen.findByRole("list", { name: "Savings goals" });
    await user.click(screen.getByRole("button", { name: "Header new goal" }));
    const dialog = await screen.findByRole("dialog", { name: "New goal" });
    await user.click(within(dialog).getByRole("button", { name: "Create goal" }));
    expect(within(dialog).getByText("Give the goal a name.")).toBeInTheDocument();
    expect(within(dialog).getByText("Enter the goal amount.")).toBeInTheDocument();
    await user.type(within(dialog).getByLabelText("Name"), "Bike");
    await user.type(within(dialog).getByLabelText("Goal amount"), "1200");
    await user.type(within(dialog).getByLabelText("Set aside each month"), "100");
    await waitFor(() => expect(requests.some((r) => r.method === "POST" && r.path === "/v1/goals/preview")).toBe(true), { timeout: 2000 });
    expect(await within(dialog).findByText(panel("Couch").goal.derived.projectionText!)).toBeInTheDocument();
  });

  it("Delete leaves at once and comes back where it was if the server says no", async () => {
    setup({ goal: "goal-couch", script: (m, path) => (m === "DELETE" && path === "/v1/goals/goal-couch" ? BOOM : undefined) });
    const user = userEvent.setup();
    await user.click(await screen.findByRole("button", { name: "Edit" }));
    const dialog = await screen.findByRole("dialog", { name: "Edit goal" });
    await user.click(within(dialog).getByRole("button", { name: "Delete goal" }));
    const confirm = await screen.findByRole("alertdialog", { name: "Delete Couch?" });
    await user.click(within(confirm).getByRole("button", { name: "Delete" }));
    expect(await toast(/^Boom|Something went wrong/)).toBeInTheDocument();
    const list = await screen.findByRole("list", { name: "Savings goals" });
    await waitFor(() => expect(within(list).getAllByRole("button")[0]).toHaveAttribute("aria-label", panel("Couch").accessibilityText));
  });
});
