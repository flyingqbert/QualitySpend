import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import createClient from "openapi-fetch";
import { useState } from "react";
import { afterEach, describe, expect, it, vi } from "vitest";
import categories from "../../../test/fixtures/categories.json";
import connections from "../../../test/fixtures/connections.json";
import goals from "../../../test/fixtures/goals.json";
import page1 from "../../../test/fixtures/transactions.json";
import type { Api, ApiPaths } from "@/api/client";
import { takeIntent } from "@/shell/intents";
import { ThemeProvider } from "@/shell/theme";
import { ToastProvider } from "@/ui";
import { Palette, SEARCH_DEBOUNCE_MS } from "./Palette";

/**
 * The command palette (PLAN §10 P5) against the typed client over a scripted fetch: the server search (debounced, with
 * its searching / no-match / error lines), what each kind of command does once the dialog has closed, and where focus
 * goes.
 */

const holder = vi.hoisted(() => ({ api: null as unknown as Api, push: vi.fn() }));
vi.mock("@/auth/SessionProvider", () => ({ useApi: () => holder.api }));
vi.mock("next/navigation", () => ({ useRouter: () => ({ push: holder.push, replace: vi.fn() }) }));

type Reply = { status: number; body?: unknown };
type Sent = { method: string; path: string; query: URLSearchParams };

function setup(script: (method: string, path: string, query: URLSearchParams) => Reply | undefined = () => undefined) {
  holder.push = vi.fn();
  const sent: Sent[] = [];
  holder.api = createClient<ApiPaths>({
    baseUrl: "http://api.test",
    Request: class extends Request {
      constructor(input: RequestInfo | URL, init?: RequestInit) {
        super(input, { ...init, signal: undefined });
      }
    },
    fetch: async (req) => {
      const url = new URL(req.url);
      sent.push({ method: req.method, path: url.pathname, query: url.searchParams });
      const s = script(req.method, url.pathname, url.searchParams);
      const search = url.searchParams.get("search")?.toLowerCase();
      const reply: Reply =
        s ??
        (req.method === "GET" && url.pathname === "/v1/goals"
          ? { status: 200, body: goals }
          : req.method === "GET" && url.pathname === "/v1/categories"
            ? { status: 200, body: categories }
            : req.method === "GET" && url.pathname === "/v1/transactions"
              ? { status: 200, body: { items: page1.items.filter((t) => t.merchant.toLowerCase().includes(search ?? "")), nextCursor: null } }
              : req.method === "GET" && url.pathname === "/v1/connections"
                ? { status: 200, body: connections }
                : req.method === "POST" && url.pathname.endsWith("/sync")
                  ? { status: 200, body: { added: 2, modified: 0, removed: 0 } }
                  : req.method === "POST" && url.pathname === "/v1/rules/apply"
                    ? { status: 200, body: { matched: 4, updated: 1 } }
                    : { status: 404, body: { code: "not_found", message: "Not found", field: null } });
      return new Response(reply.body === undefined ? null : JSON.stringify(reply.body), { status: reply.status, headers: { "content-type": "application/json" } });
    },
  });
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: Infinity }, mutations: { retry: false } } });
  const onHelp = vi.fn();
  function Harness() {
    const [open, setOpen] = useState(false);
    return (
      <>
        <button onClick={() => setOpen(true)}>Jump to…</button>
        <main id="main" tabIndex={-1} />
        <Palette open={open} onOpenChange={setOpen} onHelp={onHelp} />
      </>
    );
  }
  render(
    <QueryClientProvider client={qc}>
      <ThemeProvider>
        <ToastProvider>
          <Harness />
        </ToastProvider>
      </ThemeProvider>
    </QueryClientProvider>,
  );
  return { sent, onHelp };
}

async function openPalette() {
  await userEvent.click(screen.getByRole("button", { name: "Jump to…" }));
  const box = screen.getByRole("combobox", { name: "Search screens, actions and transactions" });
  expect(box).toHaveFocus();
  return box;
}

afterEach(() => {
  delete document.documentElement.dataset.theme;
  localStorage.clear();
});

describe("command palette", () => {
  it("opens empty with screens, actions (Add money per goal) and themes", async () => {
    setup();
    await openPalette();
    expect(screen.getByRole("dialog", { name: "Jump to" })).toBeInTheDocument();
    expect(screen.getByRole("option", { name: "Overview" })).toHaveAttribute("aria-selected", "true");
    expect(await screen.findByRole("option", { name: "Add money to Couch, $1,700 of $5,000" })).toBeInTheDocument();
    expect(screen.getByRole("option", { name: "Add money to Summer trip, $3,000 of $3,000" })).toBeInTheDocument();
    expect(screen.getByRole("option", { name: "Match the system theme, current" })).toBeInTheDocument();
  });

  it("searches transactions on the server after a pause, and opens the one picked", async () => {
    const { sent } = setup();
    const box = await openPalette();
    await userEvent.type(box, "chip");
    expect(within(screen.getByRole("listbox")).getByText("Searching transactions…")).toBeInTheDocument();
    const option = await screen.findByRole("option", { name: "Chipotle, Fri, Nov 27 · Dining out, $23.85" });
    const searches = sent.filter((r) => r.path === "/v1/transactions");
    // One request for what was typed, not one per key.
    expect(searches.map((r) => [r.query.get("search"), r.query.get("limit")])).toEqual([["chip", "5"]]);
    expect(screen.getByRole("option", { name: "All transactions matching “chip”" })).toBeInTheDocument();
    expect(option).toHaveAttribute("aria-selected", "true");
    await userEvent.keyboard("{Enter}");
    await waitFor(() => expect(holder.push).toHaveBeenCalledWith("/transactions/?q=chip&tx=txn-chipotle"));
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    // A new page: focus starts on its main, not back on the opener.
    expect(document.getElementById("main")).toHaveFocus();
  });

  it("says when nothing matches, and the read wording when the search fails", async () => {
    setup((method, path, q) => (path === "/v1/transactions" && q.get("search") === "boom" ? { status: 500, body: { code: "internal", message: "Boom", field: null } } : undefined));
    const box = await openPalette();
    await userEvent.type(box, "zzz");
    expect(await screen.findByText("No transactions match “zzz”.")).toBeInTheDocument();
    await userEvent.clear(box);
    await userEvent.type(box, "boom");
    expect(await screen.findByText("Couldn't load. Try again.")).toBeInTheDocument();
  });

  it("a single character doesn't search", async () => {
    const { sent } = setup();
    const box = await openPalette();
    await userEvent.type(box, "r");
    await act(() => new Promise((r) => setTimeout(r, SEARCH_DEBOUNCE_MS + 50)));
    expect(sent.filter((r) => r.path === "/v1/transactions")).toEqual([]);
    expect(screen.getByRole("option", { name: "Review" })).toHaveAttribute("aria-selected", "true");
  });

  it("Run all rules runs once the dialog closes, reports in a toast and returns focus to the opener", async () => {
    const { sent } = setup();
    const box = await openPalette();
    await userEvent.type(box, "run all");
    await userEvent.keyboard("{Enter}");
    await waitFor(() => expect(sent.some((r) => r.method === "POST" && r.path === "/v1/rules/apply")).toBe(true));
    expect(await screen.findByText("Rules ran. 1 transaction updated.")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Jump to…" })).toHaveFocus();
  });

  it("Sync now syncs each connected bank and says what came in", async () => {
    const { sent } = setup();
    const box = await openPalette();
    await userEvent.type(box, "sync");
    await userEvent.keyboard("{Enter}");
    expect(await screen.findByText("2 new transactions.")).toBeInTheDocument();
    expect(sent.filter((r) => r.method === "POST").map((r) => r.path)).toEqual(["/v1/connections/item-bcu/sync"]);
  });

  it("Add money opens the goal on Saving and asks it to open Add money", async () => {
    setup();
    const box = await openPalette();
    await userEvent.type(box, "couch");
    await screen.findByRole("option", { name: /^Add money to Couch/ });
    await userEvent.keyboard("{Enter}");
    await waitFor(() => expect(holder.push).toHaveBeenCalledWith("/budgets/?view=saving&goal=goal-couch"));
    expect(takeIntent("addMoney")).toEqual({ kind: "addMoney", goalId: "goal-couch" });
  });

  it("Add rule goes to Rules and asks it to open the editor", async () => {
    setup();
    const box = await openPalette();
    await userEvent.type(box, "add rule");
    await userEvent.keyboard("{Enter}");
    await waitFor(() => expect(holder.push).toHaveBeenCalledWith("/rules/"));
    expect(takeIntent("addRule")).toEqual({ kind: "addRule" });
  });

  it("a theme applies at once and is remembered", async () => {
    setup();
    await openPalette();
    await userEvent.click(screen.getByRole("option", { name: "Dark theme" }));
    await waitFor(() => expect(document.documentElement.dataset.theme).toBe("dark"));
    expect(localStorage.getItem("qs.theme")).toBe("dark");
  });

  it("Keyboard shortcuts opens the help", async () => {
    const { onHelp } = setup();
    const box = await openPalette();
    await userEvent.type(box, "keyboard");
    await userEvent.keyboard("{Enter}");
    await waitFor(() => expect(onHelp).toHaveBeenCalledTimes(1));
  });

  it("Esc closes it with nothing run, focus back on the opener", async () => {
    setup();
    await openPalette();
    await userEvent.keyboard("{Escape}");
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    await waitFor(() => expect(screen.getByRole("button", { name: "Jump to…" })).toHaveFocus());
    expect(holder.push).not.toHaveBeenCalled();
  });
});
