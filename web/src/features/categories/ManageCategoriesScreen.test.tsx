import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import createClient from "openapi-fetch";
import { describe, expect, it, vi } from "vitest";
import fixture from "../../../test/fixtures/categories.json";
import type { Api, ApiPaths } from "@/api/client";
import { categoryKeys } from "@/data/categories";
import type { Category } from "@/data/transactions";
import { ToastProvider } from "@/ui";
import { dropIndex, ManageCategoriesScreen, moved } from "./ManageCategoriesScreen";

/**
 * Manage categories (PLAN §10 P3) against the typed client over a scripted fetch: the lists and captions, keyboard
 * reorder (focus follows the row, the move is announced, the server gets every category once), New / Edit with the
 * shared name checks and `duplicate_name`, optimistic edits with rollback, archive with Undo and restore.
 */

const holder = vi.hoisted(() => ({ api: null as unknown as Api }));
vi.mock("@/auth/SessionProvider", () => ({ useApi: () => holder.api }));

const GIFTS: Category = { id: "cat-gifts", name: "Gifts", position: 7, monthlyBudgetCents: null, rollover: false, archived: true };
const ACTIVE = fixture.map((c) => c.id);

type Reply = { status: number; body?: unknown };
type Script = (method: string, path: string, body: unknown) => Reply | Promise<Reply> | undefined;

function setup(script: Script = () => undefined) {
  vi.stubGlobal("ResizeObserver", class { observe() {} unobserve() {} disconnect() {} });
  const cats: Category[] = [...structuredClone(fixture), GIFTS];
  const requests: { method: string; path: string; body: unknown }[] = [];
  holder.api = createClient<ApiPaths>({
    baseUrl: "http://api.test",
    Request: class extends Request {
      constructor(input: RequestInfo | URL, init?: RequestInit) {
        super(input, { ...init, signal: undefined });
      }
    },
    fetch: async (req) => {
      const url = new URL(req.url);
      const path = url.pathname;
      const text = await req.text();
      const body = text ? JSON.parse(text) : undefined;
      requests.push({ method: req.method, path, body });
      const scripted = await script(req.method, path, body);
      let reply: Reply;
      const one = /^\/v1\/categories\/([^/]+)$/.exec(path);
      if (scripted) reply = scripted;
      else if (req.method === "GET" && path === "/v1/categories") reply = { status: 200, body: cats.filter((c) => url.searchParams.get("includeArchived") === "true" || !c.archived) };
      else if (req.method === "POST" && path === "/v1/categories/reorder") {
        (body as { ids: string[] }).ids.forEach((cid, i) => (cats.find((c) => c.id === cid)!.position = i));
        reply = { status: 204 };
      }
      else if (req.method === "POST" && path === "/v1/categories") {
        const c = { id: "cat-new", position: cats.length, archived: false, ...(body as { name: string; monthlyBudgetCents: number | null; rollover: boolean }) };
        cats.push(c);
        reply = { status: 201, body: c };
      }
      else if (one && req.method === "PATCH") {
        const c = cats.find((x) => x.id === one[1])!;
        const u = body as Record<string, unknown>;
        Object.assign(c, {
          ...(u.name ? { name: u.name } : {}),
          ...(typeof u.monthlyBudgetCents === "number" ? { monthlyBudgetCents: u.monthlyBudgetCents } : {}),
          ...(u.clearBudget ? { monthlyBudgetCents: null } : {}),
          ...(typeof u.rollover === "boolean" ? { rollover: u.rollover } : {}),
          ...(typeof u.archived === "boolean" ? { archived: u.archived } : {}),
        });
        reply = { status: 200, body: { ...c } };
      } else reply = { status: 404, body: { code: "not_found", message: "Not found", field: null } };
      return new Response(reply.body === undefined ? null : JSON.stringify(reply.body), { status: reply.status, headers: { "content-type": "application/json" } });
    },
  });
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: Infinity }, mutations: { retry: false } } });
  render(
    <QueryClientProvider client={qc}>
      <ToastProvider>
        <ManageCategoriesScreen />
      </ToastProvider>
    </QueryClientProvider>,
  );
  return { qc, requests };
}

const activeNames = () => within(screen.getByRole("list", { name: "Active" })).getAllByRole("listitem").map((li) => li.textContent);

describe("moved / dropIndex", () => {
  it("moves one place, and not past the ends", () => {
    expect(moved(["a", "b", "c"], "a", 1)).toEqual(["b", "a", "c"]);
    expect(moved(["a", "b", "c"], "c", -2)).toEqual(["c", "a", "b"]);
    expect(moved(["a", "b", "c"], "c", 1)).toEqual(["a", "b", "c"]);
  });
  it("drops before the first row whose middle is below the pointer", () => {
    expect(dropIndex([10, 30, 50], 5)).toBe(0);
    expect(dropIndex([10, 30, 50], 31)).toBe(2);
    expect(dropIndex([10, 30, 50], 99)).toBe(3);
  });
});

describe("ManageCategoriesScreen", () => {
  it("lists the active categories in order with their budgets, then the archived ones", async () => {
    setup();
    expect(await screen.findByRole("button", { name: "Groceries $900 a month · Rolls over" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Dining out $350 a month" })).toBeInTheDocument();
    expect(activeNames()).toHaveLength(7);
    const archived = screen.getByRole("list", { name: "Archived" });
    expect(within(archived).getByText("No budget · track only")).toBeInTheDocument();
    expect(within(archived).getByRole("button", { name: "Restore Gifts" })).toBeInTheDocument();
  });

  it("keyboard reorder: Enter on Move down moves the row, focus follows it, the move is announced and saved", async () => {
    const { requests, qc } = setup();
    const user = userEvent.setup();
    await user.click(await screen.findByRole("button", { name: "Reorder" }));
    expect(screen.getByText("Drag a category, or use the arrows, to change the order.")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Move Groceries up" })).toBeDisabled();

    screen.getByRole("button", { name: "Move Groceries down" }).focus();
    await user.keyboard("{Enter}");
    expect(activeNames()[0]).toMatch(/^Dining out/);
    expect(activeNames()[1]).toMatch(/^Groceries/);
    expect(screen.getByRole("button", { name: "Move Groceries down" })).toHaveFocus();
    expect(screen.getByText("Groceries moved to position 2 of 7.")).toBeInTheDocument();
    await waitFor(() => expect(requests.find((r) => r.path === "/v1/categories/reorder")?.body).toEqual({ ids: [ACTIVE[1], ACTIVE[0], ...ACTIVE.slice(2), "cat-gifts"] }));

    // Space too, and at the end focus moves to Move up (Move down is disabled there).
    for (let i = 0; i < 5; i++) await user.keyboard(" ");
    expect(activeNames()[6]).toMatch(/^Groceries/);
    expect(screen.getByRole("button", { name: "Move Groceries up" })).toHaveFocus();
    expect(screen.getByText("Groceries moved to position 7 of 7.")).toBeInTheDocument();
    await waitFor(() => expect(requests.filter((r) => r.path === "/v1/categories/reorder")).toHaveLength(6));
    expect(qc.getQueryData<Category[]>(categoryKeys.withArchived)!.find((c) => c.id === "cat-groceries")!.position).toBe(6);

    await user.click(screen.getByRole("button", { name: "Finish reordering" }));
    expect(screen.getByRole("button", { name: "Groceries $900 a month · Rolls over" })).toBeInTheDocument();
  });

  it("a failed reorder puts the order back and says why", async () => {
    setup((method, path) => (method === "POST" && path === "/v1/categories/reorder" ? { status: 500, body: { code: "internal", message: "boom", field: null } } : undefined));
    const user = userEvent.setup();
    await user.click(await screen.findByRole("button", { name: "Reorder" }));
    await user.click(screen.getByRole("button", { name: "Move Dining out up" }));
    expect(await screen.findByText("Something went wrong. Try again.")).toBeInTheDocument();
    await waitFor(() => expect(activeNames()[0]).toMatch(/^Groceries/));
  });

  it("New category: a name already used is caught before sending, with Use Groceries; a new one is created", async () => {
    const { requests } = setup();
    const user = userEvent.setup();
    await user.click(await screen.findByRole("button", { name: "New category" }));
    const dialog = await screen.findByRole("dialog", { name: "New category" });
    const name = within(dialog).getByRole("textbox", { name: "Name" });
    expect(name).toHaveFocus();
    await user.type(name, " groceries ");
    await user.click(within(dialog).getByRole("button", { name: "Create category" }));
    expect(within(dialog).getByText("You already have a category called groceries.")).toBeInTheDocument();
    expect(within(dialog).getByRole("button", { name: "Create category" })).toBeDisabled();
    expect(requests.some((r) => r.method === "POST" && r.path === "/v1/categories")).toBe(false);

    await user.click(within(dialog).getByRole("button", { name: "Use Groceries" }));
    const edit = await screen.findByRole("dialog", { name: "Edit category" });
    expect(within(edit).getByRole("textbox", { name: "Name" })).toHaveValue("Groceries");
    await user.keyboard("{Escape}");

    await user.click(screen.getByRole("button", { name: "New category" }));
    const again = await screen.findByRole("dialog", { name: "New category" });
    await user.type(within(again).getByRole("textbox", { name: "Name" }), "Pets");
    await user.type(within(again).getByRole("textbox", { name: "Monthly budget amount" }), "50");
    await user.click(within(again).getByRole("switch", { name: "Roll over" }));
    // (Enter in a field submits too: the e2e covers it; jsdom doesn't submit through a button outside the form.)
    await user.click(within(again).getByRole("button", { name: "Create category" }));
    expect(await screen.findByText("Created Pets.")).toBeInTheDocument();
    expect(requests.find((r) => r.method === "POST" && r.path === "/v1/categories")?.body).toEqual({ name: "Pets", monthlyBudgetCents: 5000, rollover: true });
    expect(await screen.findByRole("button", { name: "Pets $50 a month · Rolls over" })).toBeInTheDocument();
  });

  it("the server's duplicate_name goes under Name", async () => {
    setup((method, path) =>
      method === "POST" && path === "/v1/categories" ? { status: 409, body: { code: "duplicate_name", message: "That name is already used", field: null } } : undefined,
    );
    const user = userEvent.setup();
    await user.click(await screen.findByRole("button", { name: "New category" }));
    const dialog = await screen.findByRole("dialog", { name: "New category" });
    await user.type(within(dialog).getByRole("textbox", { name: "Name" }), "Pets");
    await user.click(within(dialog).getByRole("button", { name: "Create category" }));
    expect(await within(dialog).findByText("That name is already used")).toBeInTheDocument();
    expect(within(dialog).getByRole("textbox", { name: "Name" })).toHaveAttribute("aria-invalid", "true");
  });

  it("Edit: one PATCH with what changed, shown at once; a failure goes back and says why", async () => {
    let fail = true;
    const reply = { resolve: (() => {}) as (r: Reply) => void };
    const { requests } = setup((method, path) => {
      if (method !== "PATCH" || path !== "/v1/categories/cat-dining") return undefined;
      if (fail) return new Promise<Reply>((res) => (reply.resolve = res));
      return undefined;
    });
    const user = userEvent.setup();
    await user.click(await screen.findByRole("button", { name: "Dining out $350 a month" }));
    let dialog = await screen.findByRole("dialog", { name: "Edit category" });
    const name = within(dialog).getByRole("textbox", { name: "Name" });
    await user.clear(name);
    await user.type(name, "Eating out");
    await user.click(within(dialog).getByRole("radio", { name: /No budget \(track only\)/ }));
    await user.click(within(dialog).getByRole("button", { name: "Save changes" }));
    // Behind the open dialog (hidden from the accessibility tree while it's open).
    expect(await screen.findByRole("button", { name: "Eating out No budget · track only", hidden: true })).toBeInTheDocument();
    expect(requests.find((r) => r.method === "PATCH")?.body).toEqual({ name: "Eating out", clearBudget: true });
    await act(async () => reply.resolve({ status: 500, body: { code: "internal", message: "boom", field: null } }));
    expect(await screen.findByText("Something went wrong. Try again.")).toBeInTheDocument();
    expect(await screen.findByRole("button", { name: "Dining out $350 a month", hidden: true })).toBeInTheDocument();

    fail = false;
    dialog = screen.getByRole("dialog", { name: "Edit category" });
    await user.click(within(dialog).getByRole("button", { name: "Save changes" }));
    expect(await screen.findByText("Saved Eating out.")).toBeInTheDocument();
  });

  it("Archive from the editor offers Undo; an archived one can be restored", async () => {
    const { requests } = setup();
    const user = userEvent.setup();
    await user.click(await screen.findByRole("button", { name: "Shopping $450 a month" }));
    const dialog = await screen.findByRole("dialog", { name: "Edit category" });
    await user.click(within(dialog).getByRole("button", { name: "Archive category" }));
    expect(await screen.findByText("Archived Shopping. Past transactions keep it.")).toBeInTheDocument();
    expect(within(screen.getByRole("list", { name: "Archived" })).getByText("Shopping")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Undo" }));
    await waitFor(() => expect(requests.filter((r) => r.method === "PATCH").map((r) => r.body)).toEqual([{ archived: true }, { archived: false }]));
    expect(await screen.findByRole("button", { name: "Shopping $450 a month" })).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Restore Gifts" }));
    expect(await screen.findByText("Restored Gifts.")).toBeInTheDocument();
    expect(await screen.findByRole("button", { name: "Gifts No budget · track only" })).toBeInTheDocument();
    expect(screen.queryByRole("list", { name: "Archived" })).toBeNull();
  });
});
