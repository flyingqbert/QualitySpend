import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import createClient from "openapi-fetch";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import connections from "../../../test/fixtures/connections.json";
import familyMember from "../../../test/fixtures/family-member.json";
import family from "../../../test/fixtures/family-solo.json";
import meMember from "../../../test/fixtures/me-member.json";
import me from "../../../test/fixtures/me.json";
import type { Api, ApiPaths } from "@/api/client";
import type { Account, Connection, Plan529 } from "@/data/connections";
import { CONTRIBUTION_FORMAT_PROBLEM, plan529MemberValues, plan529View } from "@/display";
import { ToastProvider } from "@/ui";
import { Banks } from "./Banks";

/**
 * The 529 Projection in account settings (projection.md §2–§3): the owner's saved plan and controls, the example before
 * setup with its one button, a member's read-only view with no switch at all, Hide balances with one Eye, the monthly
 * amount saving on Enter and on blur (never while invalid), and two quick saves where the later one fails.
 */

const holder = vi.hoisted(() => ({ api: null as unknown as Api }));
vi.mock("@/auth/SessionProvider", () => ({ useApi: () => holder.api }));
vi.mock("@/features/plaid/PlaidLinkProvider", () => ({ usePlaidLink: () => ({ link: vi.fn(), fix: vi.fn(), preparing: null }), isPreparing: () => false }));

const TODAY = "2026-11";
const BALANCE = 3_241_000;
const SAVED: Plan529 = { growthBp: 600, monthlyContributionCents: 25_000, drawStartMonth: "2031-08", drawYears: 4 };
const TITLE = "Kids 529 ••5521";

function withPlan(plan: Plan529 | null): Connection[] {
  const list = structuredClone(connections) as unknown as Connection[];
  const kids: Account = {
    ...structuredClone(list[1]!.accounts[0]!),
    id: "acc-529",
    name: "Kids 529",
    mask: "5521",
    type: "investment",
    subtype: "529",
    balanceCents: BALANCE,
    availableCents: null,
    setAsideCents: 0,
    spendableCents: null,
    freeToSpendCents: null,
    breakdown: [],
    plan529: plan,
  };
  list[1]!.accounts.push(kids);
  return list;
}

type Patch = { body: { plan529?: Plan529; clearPlan529?: boolean }; resolve: (status: number) => void };

/** PATCHes wait until the test answers them ([autoAnswer] answers 200 at once). */
function setup({ plan = SAVED, member = false, autoAnswer = true }: { plan?: Plan529 | null; member?: boolean; autoAnswer?: boolean } = {}) {
  const list = withPlan(plan);
  const patches: Patch[] = [];
  holder.api = createClient<ApiPaths>({
    baseUrl: "http://api.test",
    Request: class extends Request {
      constructor(input: RequestInfo | URL, init?: RequestInit) {
        super(input, { ...init, signal: undefined });
      }
    },
    fetch: async (req) => {
      const path = new URL(req.url).pathname;
      const json = (status: number, body: unknown) => new Response(JSON.stringify(body), { status, headers: { "content-type": "application/json" } });
      if (req.method === "PATCH") {
        const body = (await req.json()) as Patch["body"];
        const a = list.flatMap((c) => c.accounts).find((x) => `/v1/accounts/${x.id}` === path)!;
        return new Promise<Response>((resolve) => {
          const answer = (status: number) => {
            if (status !== 200) return resolve(json(status, { code: "internal", message: "boom", field: null }));
            if (body.plan529) a.plan529 = body.plan529;
            if (body.clearPlan529) a.plan529 = null;
            resolve(json(200, a));
          };
          patches.push({ body, resolve: answer });
          if (autoAnswer) answer(200);
        });
      }
      const body =
        path === "/v1/connections" ? list : path === "/v1/me" ? (member ? meMember : me) : path === "/v1/family" ? (member ? familyMember : family) : null;
      return json(body ? 200 : 404, body ?? { code: "not_found", message: "Not found", field: null });
    },
  });
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: Infinity } } });
  render(
    <QueryClientProvider client={qc}>
      <ToastProvider>
        <Banks />
      </ToastProvider>
    </QueryClientProvider>,
  );
  return { patches };
}

/** Opens the 529 row (its button's name starts with the title). */
async function openKids(user: ReturnType<typeof userEvent.setup>) {
  await user.click(await screen.findByRole("button", { name: new RegExp(`^${TITLE}`) }));
  return screen.findByRole("dialog", { name: TITLE });
}

beforeEach(() => {
  vi.useFakeTimers({ toFake: ["Date"] });
  vi.setSystemTime(new Date(2026, 10, 28, 15));
  localStorage.setItem("hide_balances", "false");
});
afterEach(() => {
  vi.useRealTimers();
  localStorage.clear();
});

describe("owner, plan saved", () => {
  it("shows the chart, the yearly draw and every control above the switches", async () => {
    setup();
    const panel = await openKids(userEvent.setup());
    const view = plan529View(SAVED, BALANCE, TODAY, "shown");
    expect(within(panel).getByRole("heading", { name: "Projection" })).toBeInTheDocument();
    expect(within(panel).getByText(view.readout!)).toBeInTheDocument();
    expect(within(panel).getByText(view.summary!.spoken)).toBeInTheDocument();
    expect(within(panel).getByRole("slider", { name: "Projected balance" })).toBeInTheDocument();
    expect(within(panel).getByRole("button", { name: "Draws start, August 2031" })).toBeInTheDocument();
    expect(within(panel).getByRole("group", { name: "Years of draws" })).toBeInTheDocument();
    expect(within(panel).getByRole("slider", { name: "Growth" })).toHaveValue("600");
    expect(within(panel).getByRole("slider", { name: "Growth" })).toHaveAttribute("aria-valuetext", "6% a year growth");
    expect(within(panel).getByText("0%")).toBeInTheDocument();
    expect(within(panel).getByText("12%")).toBeInTheDocument();
    expect(within(panel).getByRole("textbox", { name: "Added each month, dollars" })).toHaveValue("250");
    const show = within(panel).getByRole("switch", { name: "Show in QualitySpend" });
    expect(within(panel).getByRole("heading", { name: "Projection" }).compareDocumentPosition(show) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  });

  it("each stepper tap saves the full plan; Table shows the years", async () => {
    const { patches } = setup();
    const user = userEvent.setup();
    const panel = await openKids(user);
    await user.click(within(panel).getByRole("button", { name: "Increase Years of draws" }));
    await waitFor(() => expect(patches.map((p) => p.body)).toEqual([{ plan529: { ...SAVED, drawYears: 5 } }]));
    await user.click(within(panel).getByRole("button", { name: "Show as table" }));
    expect(within(panel).getByRole("table")).toBeInTheDocument();
    expect(within(panel).getByRole("rowheader", { name: "2026" })).toBeInTheDocument();
  });

  it("the growth slider's arrow keys save", async () => {
    const { patches } = setup();
    const user = userEvent.setup();
    const panel = await openKids(user);
    const growth = within(panel).getByRole("slider", { name: "Growth" });
    fireEvent.change(growth, { target: { value: "650" } });
    expect(growth).toHaveAttribute("aria-valuetext", "6.5% a year growth");
    expect(patches).toHaveLength(0);
    // The native change event: a drag let go, or an arrow key.
    growth.dispatchEvent(new Event("change", { bubbles: true }));
    await waitFor(() => expect(patches.map((p) => p.body.plan529?.growthBp)).toEqual([650]));
  });

  it("Draws start opens the month grid in place; a month saves and goes back", async () => {
    const { patches } = setup();
    const user = userEvent.setup();
    const panel = await openKids(user);
    await user.click(within(panel).getByRole("button", { name: "Draws start, August 2031" }));
    const grid = await screen.findByRole("dialog", { name: "Draws start" });
    expect(within(grid).getByRole("button", { name: "August 2031" })).toHaveAttribute("aria-pressed", "true");
    await user.click(within(grid).getByRole("button", { name: "September 2031" }));
    await waitFor(() => expect(patches.map((p) => p.body)).toEqual([{ plan529: { ...SAVED, drawStartMonth: "2031-09" } }]));
    expect(await screen.findByRole("button", { name: "Draws start, September 2031" })).toHaveFocus();
  });
});

describe("owner, before setup", () => {
  it("draws the example with one button; picking a month saves the default plan", async () => {
    const { patches } = setup({ plan: null });
    const user = userEvent.setup();
    const panel = await openKids(user);
    const example = plan529View(null, BALANCE, TODAY, "shown");
    expect(example.readout).toMatch(/^Example: peaks/);
    expect(within(panel).getByText(example.readout!)).toBeInTheDocument();
    expect(within(panel).queryByRole("group", { name: "Years of draws" })).toBeNull();
    expect(within(panel).queryByRole("slider", { name: "Growth" })).toBeNull();
    await user.click(within(panel).getByRole("button", { name: "Pick when draws start" }));
    const grid = await screen.findByRole("dialog", { name: "Draws start" });
    // The example month is a hint, not a choice.
    expect(within(grid).getByRole("button", { name: "August 2036, Example" })).toHaveAttribute("aria-pressed", "false");
    await user.click(within(grid).getByRole("button", { name: "Next year" }));
    await user.click(within(grid).getByRole("button", { name: "September 2037" }));
    await waitFor(() =>
      expect(patches.map((p) => p.body)).toEqual([{ plan529: { growthBp: 600, monthlyContributionCents: 0, drawStartMonth: "2037-09", drawYears: 4 } }]),
    );
    expect(await screen.findByRole("group", { name: "Years of draws" })).toBeInTheDocument();
  });

  it("closing the grid goes back to the settings, not out", async () => {
    setup({ plan: null });
    const user = userEvent.setup();
    const panel = await openKids(user);
    await user.click(within(panel).getByRole("button", { name: "Pick when draws start" }));
    await user.click(within(await screen.findByRole("dialog", { name: "Draws start" })).getByRole("button", { name: "Close" }));
    expect(await screen.findByRole("dialog", { name: TITLE })).toBeInTheDocument();
  });
});

describe("member", () => {
  it("opens only 529 rows, read-only, with no switch at all", async () => {
    setup({ member: true });
    const user = userEvent.setup();
    await screen.findByText("Matt manages the family's banks and account settings.");
    // Other rows stay plain text, not buttons.
    expect(screen.queryByRole("button", { name: /^Checking ••0000/ })).toBeNull();
    const panel = await openKids(user);
    expect(within(panel).queryAllByRole("switch")).toHaveLength(0);
    expect(within(panel).queryByRole("slider", { name: "Growth" })).toBeNull();
    expect(within(panel).queryByRole("textbox")).toBeNull();
    expect(within(panel).queryByRole("group", { name: "Years of draws" })).toBeNull();
    for (const row of plan529MemberValues(SAVED, "shown")) expect(within(panel).getByText(row.spoken)).toBeInTheDocument();
    expect(within(panel).getByText("Only Matt can change this plan.")).toBeInTheDocument();
    expect(within(panel).getByText(plan529View(SAVED, BALANCE, TODAY, "shown").readout!)).toBeInTheDocument();
  });

  it("before setup: says the owner can set one up, no chart and no button", async () => {
    setup({ member: true, plan: null });
    const panel = await openKids(userEvent.setup());
    expect(within(panel).getByText("No projection yet. Matt can set one up on this account.")).toBeInTheDocument();
    expect(within(panel).queryByRole("slider")).toBeNull();
    expect(within(panel).queryByRole("button", { name: "Pick when draws start" })).toBeNull();
  });
});

describe("Hide balances", () => {
  beforeEach(() => localStorage.setItem("hide_balances", "true"));

  it("masks chart and summary as one group; its Eye peeks both", async () => {
    setup();
    const user = userEvent.setup();
    await user.click(await screen.findByRole("button", { name: new RegExp(`^${TITLE}`) }));
    const panel = await screen.findByRole("dialog", { name: TITLE });
    const hidden = plan529View(SAVED, BALANCE, TODAY, "hidden");
    const shown = plan529View(SAVED, BALANCE, TODAY, "shown");
    expect(within(panel).getByText(hidden.readout!)).toBeInTheDocument();
    expect(within(panel).getByText(hidden.summary!.spoken)).toBeInTheDocument();
    expect(within(panel).queryByText(shown.readout!)).toBeNull();
    // The editor shows the real amount.
    expect(within(panel).getByRole("textbox", { name: "Added each month, dollars" })).toHaveValue("250");
    // One Eye for the projection (the account has no breakdown).
    const eyes = within(panel).getAllByRole("button", { name: "Show amounts" });
    expect(eyes).toHaveLength(1);
    await user.click(eyes[0]!);
    expect(within(panel).getByText(shown.readout!)).toBeInTheDocument();
    expect(within(panel).getAllByText(shown.summary!.spoken).length).toBeGreaterThan(0);
  });

  it("a member's monthly amount is masked too", async () => {
    setup({ member: true });
    const panel = await openKids(userEvent.setup());
    const added = plan529MemberValues(SAVED, "hidden").at(-1)!;
    expect(within(panel).getByText(added.spoken)).toBeInTheDocument();
    expect(added.spoken).toMatch(/hidden$/);
  });
});

describe("the monthly amount", () => {
  it("saves on Enter, not on keystrokes", async () => {
    const { patches } = setup();
    const user = userEvent.setup();
    const panel = await openKids(user);
    const field = within(panel).getByRole("textbox", { name: "Added each month, dollars" });
    await user.clear(field);
    await user.type(field, "1,250.50");
    expect(patches).toHaveLength(0);
    await user.keyboard("{Enter}");
    await waitFor(() => expect(patches.map((p) => p.body)).toEqual([{ plan529: { ...SAVED, monthlyContributionCents: 125_050 } }]));
    expect(field).toHaveValue("1,250.50");
  });

  it("saves on blur; empty is $0", async () => {
    const { patches } = setup();
    const user = userEvent.setup();
    const panel = await openKids(user);
    await user.clear(within(panel).getByRole("textbox", { name: "Added each month, dollars" }));
    await user.click(within(panel).getByRole("heading", { name: "Projection" }));
    await waitFor(() => expect(patches.map((p) => p.body)).toEqual([{ plan529: { ...SAVED, monthlyContributionCents: 0 } }]));
  });

  it("an invalid amount shows how and never saves", async () => {
    const { patches } = setup();
    const user = userEvent.setup();
    const panel = await openKids(user);
    const field = within(panel).getByRole("textbox", { name: "Added each month, dollars" });
    await user.clear(field);
    await user.type(field, "12.345{Enter}");
    expect(within(panel).getByText(CONTRIBUTION_FORMAT_PROBLEM)).toBeInTheDocument();
    expect(field).toHaveAttribute("aria-invalid", "true");
    await user.tab();
    expect(patches).toHaveLength(0);
  });
});

describe("two quick saves", () => {
  it("the second failing after the first landed rolls back to the first and says why", async () => {
    const { patches } = setup({ autoAnswer: false });
    const user = userEvent.setup();
    const panel = await openKids(user);
    const more = within(panel).getByRole("button", { name: "Increase Years of draws" });
    await user.click(more);
    await waitFor(() => expect(patches).toHaveLength(1));
    await user.click(more);
    expect(within(panel).getByText("6 years")).toBeInTheDocument();
    await act(async () => patches[0]!.resolve(200));
    await waitFor(() => expect(patches).toHaveLength(2));
    expect(patches[1]!.body.plan529?.drawYears).toBe(6);
    await act(async () => patches[1]!.resolve(500));
    expect(await screen.findByText("5 years")).toBeInTheDocument();
    expect(screen.getByRole("status")).toHaveTextContent(/\S/);
  });
});
