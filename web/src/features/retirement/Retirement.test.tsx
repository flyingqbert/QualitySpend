import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import createClient from "openapi-fetch";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import previews from "../../../test/fixtures/retirement-previews.json";
import golden from "../../../test/golden/retirement.json";
import type { Api, ApiPaths } from "@/api/client";
import { useState } from "react";
import { payForm, wizardStopSummary, type RetirementPayForm } from "@/display/retirement";
import { ToastProvider } from "@/ui";
import { AddPersonScreen } from "./AddPersonScreen";
import { RetirementScreen } from "./RetirementScreen";
import { PayFields } from "./RetirementFields";
import { RETIREMENT_WORDS as W } from "./strings";

/**
 * Retirement (P5a) against the typed client over a scripted fetch: the dock and cards say what the golden says, a tax
 * chip saves and shows the server's preview, a failed save goes back with its error, Delete shows the household
 * without the person, and the wizard checks a step before moving on.
 */

const holder = vi.hoisted(() => ({ api: null as unknown as Api, push: vi.fn() }));
vi.mock("@/auth/SessionProvider", () => ({ useApi: () => holder.api }));
vi.mock("next/navigation", () => ({ useRouter: () => ({ push: holder.push, back: vi.fn(), replace: vi.fn() }) }));

type Reply = { status: number; body?: unknown };
type Script = (method: string, path: string, body: unknown) => Reply | undefined | Promise<Reply | undefined>;
const full = golden.plans.find((p) => p.name === "Matt + Kelly")!;
const canonical = (v: unknown): unknown =>
  Array.isArray(v)
    ? v.map(canonical)
    : v && typeof v === "object"
      ? Object.fromEntries(
          Object.keys(v)
            .sort()
            .filter((k) => (v as Record<string, unknown>)[k] !== null && !(k === "people" && ((v as Record<string, unknown[]>)[k] ?? []).length === 0))
            .map((k) => [k, canonical((v as Record<string, unknown>)[k])]),
        )
      : v;

function setup(Screen: () => React.ReactNode, script: Script = () => undefined, plan: unknown = full.retirement) {
  vi.stubGlobal("ResizeObserver", class { observe() {} unobserve() {} disconnect() {} });
  vi.stubGlobal("scrollTo", () => {});
  vi.stubGlobal("matchMedia", (q: string) => ({ matches: q.includes("min-width: 1024px"), addEventListener() {}, removeEventListener() {} }));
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
      let reply = await script(req.method, path, body);
      if (!reply) {
        if (req.method === "GET" && path === "/v1/retirement") reply = { status: 200, body: plan };
        else if (path === "/v1/retirement/preview") {
          const hit = previews.find((p) => p.base === "full" && JSON.stringify(canonical(p.request)) === JSON.stringify(canonical(body)));
          reply = { status: 200, body: hit?.response ?? plan };
        } else if (req.method === "PATCH") reply = { status: 200, body: {} };
        else reply = { status: 404, body: { code: "not_found", message: "Not found", field: null } };
      }
      return new Response(reply.body === undefined ? null : JSON.stringify(reply.body), { status: reply.status, headers: { "content-type": "application/json" } });
    },
  });
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: Infinity }, mutations: { retry: false } } });
  render(
    <QueryClientProvider client={qc}>
      <ToastProvider>
        <Screen />
      </ToastProvider>
    </QueryClientProvider>,
  );
  return { requests };
}

const dock = () => screen.getByRole("complementary", { name: "Monthly income in retirement" });

beforeEach(() => {
  vi.useFakeTimers({ toFake: ["Date"] });
  vi.setSystemTime(new Date("2026-11-28T15:00:00"));
  holder.push.mockReset();
});
afterEach(() => {
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

describe("Retirement", () => {
  it("shows the server's figures, worded as the golden", async () => {
    setup(RetirementScreen);
    expect(await screen.findByText(full.income.spendDownAfterTax)).toBeInTheDocument();
    expect(within(dock()).getByText(full.income.keepPrincipalAfterTax)).toBeInTheDocument();
    expect(screen.getByRole("slider", { name: "Balance over time" })).toHaveAttribute("aria-valuetext", full.chart.readout);
    for (const c of full.cards) expect(screen.getByRole("button", { name: c.balanceDescription })).toBeInTheDocument();
  });

  it("a tax chip saves and the dock shows the preview of it", async () => {
    const { requests } = setup(RetirementScreen);
    const user = userEvent.setup();
    await user.click(await screen.findByRole("button", { name: full.income.taxLinkDescription }));
    await user.click(within(screen.getByRole("dialog", { name: "Tax in retirement" })).getByRole("button", { name: "25%" }));
    const preview = previews.find((p) => JSON.stringify(canonical(p.request)) === JSON.stringify({ settings: { taxRateBp: 2500 } }))!;
    const after = Math.round(preview.response.projection!.spendDownMonthly.afterTaxCents / 100).toLocaleString("en-US");
    expect(await within(dock()).findByText(`$${after}`)).toBeInTheDocument();
    expect(requests.filter((r) => r.method === "PATCH").map((r) => r.body)).toEqual([{ taxRateBp: 2500 }]);
  });

  it("a failed save goes back, with the save's error", async () => {
    setup(RetirementScreen, (m) => (m === "PATCH" ? { status: 500, body: { code: "internal", message: "Boom", field: null } } : undefined));
    const user = userEvent.setup();
    await user.click(await screen.findByRole("button", { name: full.income.taxLinkDescription }));
    await user.click(within(screen.getByRole("dialog", { name: "Tax in retirement" })).getByRole("button", { name: "25%" }));
    expect(await screen.findByText("Something went wrong. Try again.")).toBeInTheDocument();
    await waitFor(() => expect(within(dock()).getByRole("button", { name: full.income.taxLinkDescription })).toBeInTheDocument());
  });

  it("Delete says what the household has left, from a preview without the person", async () => {
    setup(RetirementScreen);
    const user = userEvent.setup();
    await user.click(await screen.findByRole("button", { name: "Kelly's settings" }));
    await user.click(within(screen.getByRole("dialog", { name: "Kelly's settings" })).getByRole("button", { name: "Delete person" }));
    const kelly = full.editors.find((e) => e.id === "person-kelly")!;
    expect(await screen.findByText(`Household income drops to ${kelly.deleteMonthly} a month after tax (spend it down). This can't be undone.`)).toBeInTheDocument();
  });

  it("with nobody yet, the empty state opens the wizard", async () => {
    setup(RetirementScreen, () => undefined, { ...full.retirement, people: [], projection: null });
    const user = userEvent.setup();
    await user.click(await screen.findByRole("button", { name: "Add a person" }));
    expect(holder.push).toHaveBeenCalledWith("/retirement/add/");
  });
});

const mattPlan = golden.plans.find((p) => p.name === "Matt")!.retirement;
const wizardPreviews = previews.filter((p) => p.base === "matt");
const summaryOf = (i: number) => wizardStopSummary(wizardPreviews[i]!.response.projection!.people.find((x) => x.personId !== "person-matt")!);

/** Who, pay and balance answered on Matt's plan; Next lands on the dates step. */
async function toDates(user: ReturnType<typeof userEvent.setup>, balance = "1") {
  await screen.findByRole("heading", { name: "Who are you adding?" });
  await user.type(screen.getByRole("textbox", { name: "Name" }), "Kelly");
  for (let i = 0; i < 5; i++) await user.click(screen.getByRole("button", { name: "Previous year" }));
  await user.click(screen.getByRole("button", { name: "July 1981" }));
  await user.click(screen.getByRole("button", { name: "Next" }));
  await user.type(await screen.findByRole("textbox", { name: "Salary, per year" }), "1");
  await user.click(screen.getByRole("button", { name: "Next" }));
  await user.type(await screen.findByRole("textbox", { name: "Balance in dollars" }), balance);
  await user.click(screen.getByRole("button", { name: "Next" }));
  await screen.findByRole("heading", { name: "When does Kelly stop working?" });
}

describe("Add a person", () => {
  it("an answer changed after the figures came never shows the old figures as the new ones", async () => {
    let calls = 0;
    let release!: () => void;
    const held = new Promise<void>((r) => (release = r));
    setup(
      AddPersonScreen,
      async (m, path) => {
        if (path !== "/v1/retirement/preview") return undefined;
        calls++;
        if (calls === 1) return { status: 200, body: wizardPreviews[0]!.response };
        await held;
        return { status: 200, body: wizardPreviews[1]!.response };
      },
      mattPlan,
    );
    const user = userEvent.setup();
    await toDates(user);
    expect(await screen.findByText(summaryOf(0))).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Back" }));
    const field = await screen.findByRole("textbox", { name: "Balance in dollars" });
    await user.clear(field);
    await user.type(field, "2");
    await user.click(screen.getByRole("button", { name: "Next" }));
    await screen.findByRole("heading", { name: "When does Kelly stop working?" });
    expect(screen.queryByText(summaryOf(0))).not.toBeInTheDocument();
    expect(screen.getByText("Working out the numbers…")).toBeInTheDocument();
    release();
    expect(await screen.findByText(summaryOf(1))).toBeInTheDocument();
  });

  it("a failed preview says so, shows no figures and Save waits", async () => {
    setup(AddPersonScreen, (m, path) => (path === "/v1/retirement/preview" ? { status: 500, body: { code: "internal", message: "Boom", field: null } } : undefined), mattPlan);
    const user = userEvent.setup();
    await toDates(user);
    expect(await screen.findByText(/^Couldn't work out the numbers for these answers\./)).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Next" }));
    await user.click(await screen.findByRole("button", { name: "Next" }));
    await screen.findByRole("heading", { name: "Check the answers" });
    expect(screen.getByText(/^Couldn't work out the numbers/)).toBeInTheDocument();
    expect(screen.queryByText(/^At 7% \/ 5%/)).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Save" })).toBeDisabled();
  });

  it("Next checks the step first, then moves on", async () => {
    setup(AddPersonScreen, () => undefined, { ...full.retirement, people: [], projection: null });
    const user = userEvent.setup();
    await screen.findByRole("heading", { name: "Who are you adding?" });
    await user.click(screen.getByRole("button", { name: "Next" }));
    expect(screen.getByText("Step 1 of 5")).toBeInTheDocument();
    expect(screen.getByRole("progressbar", { name: "Progress" })).toHaveAttribute("aria-valuenow", "1");
    await user.type(screen.getByRole("textbox", { name: "Name" }), "Ann");
    await user.click(screen.getAllByRole("button", { name: /^January / })[0]!);
    await user.click(screen.getByRole("button", { name: "Next" }));
    expect(await screen.findByRole("heading", { name: "Pay and contributions" })).toBeInTheDocument();
    expect(screen.getByText("Step 2 of 5")).toBeInTheDocument();
  });

  it("at 2 people it says so instead", async () => {
    setup(AddPersonScreen);
    expect(await screen.findByText("Retirement already covers 2 people. Delete one to add someone else.")).toBeInTheDocument();
  });
});

describe("Pay editor", () => {
  function Pay({ initial }: { initial: RetirementPayForm }) {
    const [form, setForm] = useState(initial);
    return <PayFields form={form} summary={null} onChange={setForm} />;
  }

  it("at 0% Puts in, the match fields are off and say why; a contribution turns them on", async () => {
    render(<Pay initial={payForm({ salaryText: "90,000", contributionText: "0", matchText: "50", matchUpToText: "6" })} />);
    const adds = screen.getByRole("textbox", { name: /^Employer adds/ });
    const cap = screen.getByRole("textbox", { name: /^Match stops at/ });
    expect(adds).toBeDisabled();
    expect(cap).toBeDisabled();
    expect(adds).toHaveAccessibleDescription("Match applies once you put something in");
    expect(cap).toHaveAccessibleDescription("Match applies once you put something in");
    // Said once on screen, under Employer adds.
    expect(screen.getAllByText("Match applies once you put something in").filter((e) => !e.classList.contains("visually-hidden"))).toHaveLength(1);

    await userEvent.type(screen.getByRole("textbox", { name: /^Puts in/ }), "{Backspace}4");
    expect(adds).toBeEnabled();
    expect(cap).toBeEnabled();
    expect(screen.queryByText("Match applies once you put something in")).toBeNull();
    expect(adds).toHaveValue("50");
  });

  it("Puts in switches between % of pay and $ a month, keeping what each had", async () => {
    render(<Pay initial={payForm({ salaryText: "90,000", contributionText: "4", matchText: "50", matchUpToText: "6" })} />);
    const user = userEvent.setup();
    const putsIn = within(screen.getByRole("group", { name: "Puts in as" }));
    const percentChip = putsIn.getByRole("button", { name: "% of pay" });
    const amountChip = putsIn.getByRole("button", { name: "$ a month" });
    expect(percentChip).toHaveAttribute("aria-pressed", "true");
    expect(screen.getByRole("textbox", { name: "Puts in, of pay, percent" })).toHaveValue("4");

    await user.click(amountChip);
    expect(amountChip).toHaveAttribute("aria-pressed", "true");
    const dollars = screen.getByRole("textbox", { name: "Puts in, dollars a month" });
    expect(dollars).toHaveValue("");
    // $0 a month: the match has nothing to match.
    expect(screen.getByRole("textbox", { name: /^Employer adds/ })).toBeDisabled();
    await user.type(dollars, "500");
    expect(screen.getByRole("textbox", { name: /^Employer adds/ })).toBeEnabled();

    await user.click(percentChip);
    expect(screen.getByRole("textbox", { name: "Puts in, of pay, percent" })).toHaveValue("4");
    await user.click(amountChip);
    expect(screen.getByRole("textbox", { name: "Puts in, dollars a month" })).toHaveValue("500");
  });

  it("Employer adds as $ a month hides Match stops at and stays on at 0% Puts in", async () => {
    render(<Pay initial={payForm({ salaryText: "90,000", contributionText: "0", matchText: "50", matchUpToText: "6" })} />);
    const user = userEvent.setup();
    expect(screen.getByRole("textbox", { name: /^Match stops at/ })).toBeInTheDocument();
    await user.click(within(screen.getByRole("group", { name: "Employer adds as" })).getByRole("button", { name: "$ a month" }));
    const dollars = screen.getByRole("textbox", { name: "Employer adds, dollars a month" });
    expect(dollars).toBeEnabled();
    expect(screen.queryByRole("textbox", { name: /^Match stops at/ })).toBeNull();
    expect(screen.queryByText("Match applies once you put something in")).toBeNull();
    await user.click(within(screen.getByRole("group", { name: "Employer adds as" })).getByRole("button", { name: "% of contribution" }));
    expect(screen.getByRole("textbox", { name: /^Match stops at/ })).toHaveValue("6");
    expect(screen.getByRole("textbox", { name: /^Employer adds/ })).toHaveValue("50");
  });

  it("a contribution that isn't a valid percent yet leaves the match on", () => {
    render(<Pay initial={payForm({ contributionText: "abc" })} />);
    expect(screen.getByRole("textbox", { name: /^Employer adds/ })).toBeEnabled();
  });
});

describe("Hide balances", () => {
  beforeEach(() => localStorage.setItem("hide_balances", "true"));
  afterEach(() => localStorage.clear());

  /** Every name, value and description screen readers get, plus everything visually hidden. */
  const spoken = () => {
    const out: string[] = [];
    for (const el of document.querySelectorAll("*")) {
      for (const a of ["aria-label", "aria-valuetext"]) {
        const v = el.getAttribute(a);
        if (v) out.push(v);
      }
      if (el.classList.contains("visually-hidden") && el.textContent) out.push(el.textContent);
    }
    return out;
  };
  /** What's on screen, without the visually hidden parts. */
  const visible = () => {
    const copy = document.body.cloneNode(true) as HTMLElement;
    copy.querySelectorAll(".visually-hidden").forEach((n) => n.remove());
    return copy.textContent ?? "";
  };

  it("masks every amount: no $ figure on screen, nothing said has one or a bullet", async () => {
    setup(RetirementScreen);
    const hidden = full.hidden;
    await screen.findByRole("complementary", { name: "Monthly income in retirement" });
    expect(within(dock()).getAllByText(hidden.income.spendDownAfterTax)).not.toHaveLength(0);
    expect(screen.getByRole("slider", { name: "Balance over time" })).toHaveAttribute("aria-valuetext", hidden.chart.readoutSpoken);
    for (const c of hidden.cards) expect(screen.getByRole("button", { name: c.balanceDescription })).toBeInTheDocument();
    // The assumptions footnote's "ends at $0" is a rule, not an amount.
    expect(visible().replace(W.assumptions, "")).not.toMatch(/\$\d/);
    for (const s of spoken()) {
      expect(s).not.toMatch(/\$\d/);
      expect(s).not.toContain("•");
    }
  });

  it("an Eye peeks its group only; another Eye moves the peek; the same Eye masks again", async () => {
    setup(RetirementScreen);
    const user = userEvent.setup();
    await screen.findByRole("complementary", { name: "Monthly income in retirement" });
    await user.click(within(dock()).getByRole("button", { name: "Show amounts" }));
    expect(within(dock()).getByText(full.income.spendDownAfterTax)).toBeInTheDocument();
    expect(within(dock()).getByRole("button", { name: "Hide amounts" })).toBeInTheDocument();
    expect(screen.getByRole("slider", { name: "Balance over time" })).toHaveAttribute("aria-valuetext", full.hidden.chart.readoutSpoken);
    // The chart's Eye: the chart shows, the dock masks again.
    const chart = screen.getByRole("slider", { name: "Balance over time" }).closest("section")!;
    await user.click(within(chart as HTMLElement).getByRole("button", { name: "Show amounts" }));
    expect(screen.getByRole("slider", { name: "Balance over time" })).toHaveAttribute("aria-valuetext", full.chart.readout);
    expect(within(dock()).queryByText(full.income.spendDownAfterTax)).toBeNull();
    await user.click(within(chart as HTMLElement).getByRole("button", { name: "Hide amounts" }));
    expect(screen.getByRole("slider", { name: "Balance over time" })).toHaveAttribute("aria-valuetext", full.hidden.chart.readoutSpoken);
  });

  it("turning it off in another tab shows everything and drops the Eyes", async () => {
    setup(RetirementScreen);
    await screen.findByRole("complementary", { name: "Monthly income in retirement" });
    act(() => {
      localStorage.setItem("hide_balances", "false");
      window.dispatchEvent(new StorageEvent("storage", { key: "hide_balances" }));
    });
    expect(within(dock()).getByText(full.income.spendDownAfterTax)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Show amounts" })).toBeNull();
  });

  it("settings rows and Delete are masked (no preview asked for); the balance editor shows the real value", async () => {
    const { requests } = setup(RetirementScreen);
    const user = userEvent.setup();
    await user.click(await screen.findByRole("button", { name: "Kelly's settings" }));
    const settings = screen.getByRole("dialog", { name: "Kelly's settings" });
    const kelly = full.hidden.settings[1]!;
    expect(within(settings).getByRole("button", { name: `Balance today, ${kelly.balanceSpoken}` })).toBeInTheDocument();
    expect(within(settings).getByRole("button", { name: `Pay and contributions, ${kelly.paySpoken}` })).toBeInTheDocument();
    expect(within(settings).getByText(kelly.payText)).toBeInTheDocument();
    await user.click(within(settings).getByRole("button", { name: "Delete person" }));
    expect(await screen.findByText("Household income drops to $•••• a month after tax (spend it down). This can't be undone.")).toBeInTheDocument();
    expect(requests.filter((r) => r.path === "/v1/retirement/preview" && JSON.stringify(r.body).includes("person-kelly"))).toHaveLength(0);
  });
});
