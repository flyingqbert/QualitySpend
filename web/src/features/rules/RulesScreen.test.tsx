import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import createClient from "openapi-fetch";
import { describe, expect, it, vi } from "vitest";
import categories from "../../../test/fixtures/categories.json";
import connections from "../../../test/fixtures/connections.json";
import labels from "../../../test/fixtures/labels.json";
import fixture from "../../../test/fixtures/rules.json";
import type { Api, ApiPaths } from "@/api/client";
import type { Rule } from "@/data/transactions";
import { ToastProvider } from "@/ui";
import { normalize, NEW_RULE, validate } from "./ruleEditor";
import { RulesScreen } from "./RulesScreen";

/**
 * Rules (PLAN §10 P4a) against the typed client over a scripted fetch: rows and their names, the editor's
 * `RuleDraft.problems` checks and saved value, `duplicate_rule` under the value, an optimistic switch that goes back
 * with the save error, keyboard reorder with its announcement, delete with confirmation, and Run all rules.
 */

const holder = vi.hoisted(() => ({ api: null as unknown as Api }));
vi.mock("@/auth/SessionProvider", () => ({ useApi: () => holder.api }));

type Reply = { status: number; body?: unknown };
type Script = (method: string, path: string, body: unknown) => Reply | Promise<Reply | undefined> | undefined;
const BOOM: Reply = { status: 500, body: { code: "internal", message: "Boom", field: null } };

function setup(script: Script = () => undefined, rules: Rule[] = structuredClone(fixture) as Rule[]) {
  vi.stubGlobal("ResizeObserver", class { observe() {} unobserve() {} disconnect() {} });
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
      const scripted = await script(req.method, path, body);
      const one = /^\/v1\/rules\/([^/]+)$/.exec(path);
      let reply: Reply;
      if (scripted) reply = scripted;
      else if (req.method === "GET" && path === "/v1/rules") reply = { status: 200, body: rules };
      else if (req.method === "GET" && path === "/v1/categories") reply = { status: 200, body: categories };
      else if (req.method === "GET" && path === "/v1/labels") reply = { status: 200, body: labels };
      else if (req.method === "GET" && path === "/v1/connections") reply = { status: 200, body: connections };
      else if (req.method === "POST" && path === "/v1/rules") {
        const b = body as Rule & { applyToPast: boolean };
        const rule = { ...b, id: "rule-new", position: rules.length };
        delete (rule as { applyToPast?: boolean }).applyToPast;
        rules.push(rule);
        reply = { status: 201, body: { rule, applied: b.applyToPast ? { matched: 3, updated: 2 } : null } };
      } else if (one && req.method === "PUT") {
        const i = rules.findIndex((r) => r.id === one[1]);
        const b = { ...(body as Rule & { applyToPast?: boolean }) };
        delete b.applyToPast;
        rules[i] = { ...rules[i]!, ...b };
        reply = { status: 200, body: { rule: rules[i], applied: null } };
      } else if (one && req.method === "DELETE") {
        rules.splice(rules.findIndex((r) => r.id === one[1]), 1);
        reply = { status: 204 };
      } else if (req.method === "POST" && path === "/v1/rules/reorder") {
        (body as { ids: string[] }).ids.forEach((id, i) => (rules.find((r) => r.id === id)!.position = i));
        reply = { status: 204 };
      } else if (req.method === "POST" && path === "/v1/rules/apply") reply = { status: 200, body: { matched: 4, updated: 1 } };
      else reply = { status: 404, body: { code: "not_found", message: "Not found", field: null } };
      return new Response(reply.body === undefined ? null : JSON.stringify(reply.body), { status: reply.status, headers: { "content-type": "application/json" } });
    },
  });
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: Infinity }, mutations: { retry: false } } });
  render(
    <QueryClientProvider client={qc}>
      <ToastProvider>
        <RulesScreen />
      </ToastProvider>
    </QueryClientProvider>,
  );
  return { qc, requests };
}

const list = () => screen.getByRole("list", { name: "Rules, in the order they run" });
const toast = (text: string) => screen.findByText(text, { selector: "[role=status] *, [role=status]" });

describe("ruleEditor", () => {
  it("a new field picks a valid condition and clears the value; fixing a field clears its error", () => {
    const withErrors = { ...NEW_RULE, value: "Costco", valueError: "x", thenError: "y" };
    const amount = normalize(withErrors, { ...withErrors, field: "amount" });
    expect(amount).toMatchObject({ op: "gt", value: "", valueError: null, thenError: "y" });
    expect(normalize(amount, { ...amount, labelIds: ["label-kids"] }).thenError).toBeNull();
    expect(normalize(amount, { ...amount, field: "account" }).op).toBe("is");
  });

  it("validate reports the problems in Android's words, else the draft with the amount as 50.00", () => {
    expect(validate({ ...NEW_RULE, field: "amount", op: "gt", value: "abc" }).editor).toMatchObject({
      valueError: "Enter an amount like 50 or 49.99.",
      thenError: "Choose a category or at least one label.",
    });
    expect(validate({ ...NEW_RULE, field: "amount", op: "gt", value: " $50 ", categoryId: "cat-household" }).draft).toEqual({
      field: "amount",
      op: "gt",
      value: "50.00",
      categoryId: "cat-household",
      labelIds: [],
      enabled: true,
    });
  });
});

describe("RulesScreen", () => {
  it("lists the rules in order with their category, labels and switch names", async () => {
    setup();
    await waitFor(() => expect(within(list()).getAllByRole("listitem")).toHaveLength(3));
    const rows = within(list()).getAllByRole("listitem");
    expect(rows[1]).toHaveTextContent("Merchant is “Wayzata Public Schools”");
    expect(rows[1]).toHaveTextContent("Kids & school");
    expect(rows[1]).toHaveTextContent("Kids");
    expect(within(rows[0]!).getByRole("switch", { name: "Rule 1: Merchant contains “Holiday” to Gas & transit" })).toBeChecked();
    expect(within(rows[2]!).getByRole("button", { name: "Edit rule 3" })).toBeInTheDocument();
  });

  it("search shows from six rules: matching rows keep their numbers, Reorder and Run all wait, and no match offers Clear search", async () => {
    const user = userEvent.setup();
    const extra = (id: string, value: string, categoryId: string, position: number): Rule =>
      ({ id, field: "merchant", op: "contains", value, categoryId, labelIds: [], position, enabled: true }) as Rule;
    const rules = [...(structuredClone(fixture) as Rule[]), extra("r-aldi", "Aldi", "cat-groceries", 3), extra("r-shell", "Shell", "cat-gas", 4), extra("r-tj", "Trader Joe", "cat-groceries", 5)];
    setup(() => undefined, rules);
    await waitFor(() => expect(within(list()).getAllByRole("listitem")).toHaveLength(6));
    await user.type(screen.getByRole("searchbox", { name: "Search rules" }), "groceries");
    await waitFor(() => expect(within(list()).getAllByRole("listitem")).toHaveLength(3));
    expect(within(list()).getByRole("button", { name: "Edit rule 6" })).toBeInTheDocument();
    expect(screen.getByText("Showing 3 of 6 rules")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Reorder" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Run all rules" })).not.toBeInTheDocument();
    await user.type(screen.getByRole("searchbox", { name: "Search rules" }), " netflix");
    expect(await screen.findByText("No rules match")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Clear search" }));
    await waitFor(() => expect(within(list()).getAllByRole("listitem")).toHaveLength(6));
  });

  it("no search box with fewer than six rules", async () => {
    setup();
    await waitFor(() => expect(within(list()).getAllByRole("listitem")).toHaveLength(3));
    expect(screen.queryByRole("searchbox", { name: "Search rules" })).not.toBeInTheDocument();
  });

  it("Save checks the rule first; a new amount rule goes out as 50.00, applied to past transactions", async () => {
    const user = userEvent.setup();
    const { requests } = setup();
    await user.click(await screen.findByRole("button", { name: "Add rule" }));
    const dialog = await screen.findByRole("dialog", { name: "New rule" });
    expect(within(dialog).getByRole("textbox", { name: "Value" })).toHaveFocus();
    await user.click(within(dialog).getByRole("button", { name: "Save rule" }));
    expect(within(dialog).getByText("Enter what to match.")).toBeInTheDocument();
    expect(within(dialog).getByText("Choose a category or at least one label.")).toBeInTheDocument();
    expect(requests.filter((r) => r.method === "POST")).toHaveLength(0);

    await user.click(within(dialog).getByRole("button", { name: "Amount" }));
    expect(within(dialog).getByRole("button", { name: "is more than" })).toHaveAttribute("aria-pressed", "true");
    await user.type(within(dialog).getByRole("textbox", { name: "Value" }), "50");
    await user.click(within(dialog).getByRole("button", { name: /^Categorize as/ }));
    await user.click(await screen.findByRole("radio", { name: "Household" }));
    expect(within(dialog).queryByText("Choose a category or at least one label.")).toBeNull();
    await user.type(within(dialog).getByRole("textbox", { name: "Value" }), "{Enter}");
    await toast("Rule saved. 2 past transactions updated.");
    expect(requests.find((r) => r.method === "POST" && r.path === "/v1/rules")!.body).toEqual({
      field: "amount",
      op: "gt",
      value: "50.00",
      categoryId: "cat-household",
      labelIds: [],
      enabled: true,
      applyToPast: true,
    });
    await waitFor(() => expect(within(list()).getAllByRole("listitem")).toHaveLength(4));
    expect(within(list()).getAllByRole("listitem")[3]).toHaveTextContent("Amount is more than $50");
  });

  it("duplicate_rule is said under the value and the editor stays open", async () => {
    const user = userEvent.setup();
    setup((m, p) => (m === "POST" && p === "/v1/rules" ? { status: 409, body: { code: "duplicate_rule", message: "Duplicate", field: null } } : undefined));
    await user.click(await screen.findByRole("button", { name: "Add rule" }));
    const dialog = await screen.findByRole("dialog", { name: "New rule" });
    await user.type(within(dialog).getByRole("textbox", { name: "Value" }), "Costco");
    await user.click(within(dialog).getByRole("button", { name: "Kids" }));
    await user.keyboard("{Control>}{Enter}{/Control}");
    expect(await within(dialog).findByText("You already have a rule for this. Edit that one instead.")).toBeInTheDocument();
    expect(within(dialog).getByRole("textbox", { name: "Value" })).toHaveAttribute("aria-invalid", "true");
  });

  it("an edit opens with the rule as saved and doesn't re-apply it unless asked", async () => {
    const user = userEvent.setup();
    const { requests } = setup();
    await user.click(await screen.findByRole("button", { name: "Edit rule 2" }));
    const dialog = await screen.findByRole("dialog", { name: "Edit rule" });
    expect(within(dialog).getByRole("textbox", { name: "Value" })).toHaveValue("Wayzata Public Schools");
    expect(within(dialog).getByRole("button", { name: "Kids" })).toHaveAttribute("aria-pressed", "true");
    expect(within(dialog).getByRole("switch", { name: /^Apply to past transactions/ })).not.toBeChecked();
    await user.click(within(dialog).getByRole("switch", { name: /^Rule is on/ }));
    await user.click(within(dialog).getByRole("button", { name: "Save rule" }));
    await toast("Rule saved.");
    expect(requests.find((r) => r.method === "PUT")!.body).toMatchObject({ enabled: false, applyToPast: false, labelIds: ["label-kids"] });
  });

  it("a switch flips at once; a failed save puts it back and says why", async () => {
    const user = userEvent.setup();
    let release!: () => void;
    const gate = new Promise<void>((r) => (release = r));
    setup(async (m) => {
      if (m !== "PUT") return undefined;
      await gate;
      return BOOM;
    });
    const sw = await screen.findByRole("switch", { name: /^Rule 3:/ });
    await user.click(sw);
    expect(sw).not.toBeChecked();
    release();
    await waitFor(() => expect(screen.getByRole("switch", { name: /^Rule 3:/ })).toBeChecked());
    expect(await screen.findByText(/^Boom|Something went wrong/)).toBeInTheDocument();
  });

  it("keyboard reorder: Move down, focus follows the row, the move is announced and sent", async () => {
    const user = userEvent.setup();
    const { requests } = setup();
    await user.click(await screen.findByRole("button", { name: "Reorder" }));
    const down = screen.getByRole("button", { name: "Move Merchant contains “Holiday” down" });
    down.focus();
    await user.keyboard("{Enter}");
    await waitFor(() => expect(screen.getByRole("button", { name: "Move Merchant contains “Holiday” down" })).toHaveFocus());
    expect(screen.getByText("Rule moved to position 2 of 3.")).toBeInTheDocument();
    await waitFor(() => expect(requests.find((r) => r.path === "/v1/rules/reorder")?.body).toEqual({ ids: ["rule-schools", "rule-holiday", "rule-costco"] }));
  });

  it("Delete asks first, then the row goes", async () => {
    const user = userEvent.setup();
    const { requests } = setup();
    await user.click(await screen.findByRole("button", { name: "Edit rule 3" }));
    const dialog = await screen.findByRole("dialog", { name: "Edit rule" });
    await user.click(within(dialog).getByRole("button", { name: "Delete rule" }));
    const confirm = await screen.findByRole("alertdialog", { name: "Delete this rule?" });
    expect(confirm).toHaveTextContent("Costco will stop being filed automatically.");
    await user.click(within(confirm).getByRole("button", { name: "Delete rule" }));
    await toast("Rule deleted.");
    expect(requests.some((r) => r.method === "DELETE" && r.path === "/v1/rules/rule-costco")).toBe(true);
    expect(within(list()).getAllByRole("listitem")).toHaveLength(2);
  });

  it("Run all rules says how many it re-filed", async () => {
    const user = userEvent.setup();
    setup();
    await user.click(await screen.findByRole("button", { name: "Run all rules" }));
    await toast("Rules ran. 1 transaction updated.");
  });

  it("no rules: the empty state offers Add rule", async () => {
    setup(undefined, []);
    expect(await screen.findByRole("heading", { name: "No rules yet" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Run all rules" })).toBeNull();
  });

  it("a failed load says the read message with Try again", async () => {
    setup((m, p) => (m === "GET" && p === "/v1/rules" ? BOOM : undefined));
    expect(await screen.findByRole("button", { name: "Try again" })).toBeInTheDocument();
  });
});
