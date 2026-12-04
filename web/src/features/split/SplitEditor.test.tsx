import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import createClient from "openapi-fetch";
import type { ReactNode } from "react";
import { describe, expect, it, vi } from "vitest";
import categories from "../../../test/fixtures/categories.json";
import connections from "../../../test/fixtures/connections.json";
import fixture from "../../../test/fixtures/transactions.json";
import type { Api, ApiPaths } from "@/api/client";
import { txKeys, type TxnPages } from "@/data/txnCache";
import { EMPTY_FILTER, type Txn } from "@/data/txnFilter";
import { ToastProvider } from "@/ui";
import { SplitEditor } from "./SplitEditor";

/**
 * The split editor (PLAN §10 P3) against the typed client over a scripted fetch: the live balance while typing (the
 * auto line takes the rest), Save sends the lines and patches every list at once, lines that don't add up are refused
 * here and by the server (`split_mismatch`, said by the balance), and Remove split offers Undo.
 */

const holder = vi.hoisted(() => ({ api: null as unknown as Api }));
vi.mock("@/auth/SessionProvider", () => ({ useApi: () => holder.api }));

const rows = fixture.items as Txn[];
const byId = (id: string) => rows.find((t) => t.id === id)!;
const ALL = txKeys.list(EMPTY_FILTER);

type Reply = { status: number; body?: unknown };
type Script = (method: string, path: string, body: unknown) => Reply | Promise<Reply> | undefined;

function setup(id: string, script: Script = () => undefined) {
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
      const reply: Reply = (await script(req.method, path, body)) ??
        (req.method === "GET" && path === "/v1/categories"
          ? { status: 200, body: categories }
          : req.method === "GET" && path === "/v1/connections"
            ? { status: 200, body: connections }
            : { status: 404, body: { code: "not_found", message: "Not found", field: null } });
      return new Response(reply.body === undefined ? null : JSON.stringify(reply.body), { status: reply.status, headers: { "content-type": "application/json" } });
    },
  });
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false, staleTime: Infinity }, mutations: { retry: false } } });
  qc.setQueryData<TxnPages>(ALL, { pages: [{ items: rows, nextCursor: null }], pageParams: [null] });
  const done = vi.fn();
  const wrapper = ({ children }: { children: ReactNode }) => (
    <QueryClientProvider client={qc}>
      <ToastProvider>{children}</ToastProvider>
    </QueryClientProvider>
  );
  render(
    <SplitEditor
      id={id}
      onDone={done}
      frame={({ body, footer }) => (
        <>
          {body}
          {footer}
        </>
      )}
    />,
    { wrapper },
  );
  const listRow = () => qc.getQueryData<TxnPages>(ALL)!.pages[0]!.items.find((t) => t.id === id);
  return { requests, done, listRow };
}

const status = () => screen.getByRole("status", { name: "Split balance" });
const amount = (n: number) => screen.getByRole("textbox", { name: `Amount for line ${n}` });

async function pickLine(user: ReturnType<typeof userEvent.setup>, n: number, category: string) {
  await user.click(screen.getByRole("button", { name: new RegExp(`^Category ${n} `) }));
  const dialog = await screen.findByRole("dialog", { name: `Category for line ${n}` });
  await user.click(within(dialog).getByRole("radio", { name: category }));
}

describe("SplitEditor", () => {
  it("a new split: the last line takes the rest while typing; Save sends the lines and patches the row at once", async () => {
    const reply = { resolve: (() => {}) as (r: Reply) => void };
    const { requests, done, listRow } = setup("txn-cub", (method) =>
      method === "PUT" ? new Promise<Reply>((res) => (reply.resolve = res)) : undefined,
    );
    const user = userEvent.setup();
    await screen.findByRole("heading", { name: "Cub Foods" });
    expect(amount(1)).toHaveValue("86.42");
    expect(amount(1)).toHaveFocus();
    await waitFor(() => expect(screen.getByRole("button", { name: "Category 1 Groceries" })).toBeInTheDocument());
    expect(status()).toHaveTextContent("Choose a category for line 2");

    await user.clear(amount(1));
    await user.type(amount(1), "50");
    expect(amount(2)).toHaveValue("36.42");
    await pickLine(user, 2, "Household");
    expect(status()).toHaveTextContent("Fully allocated$86.42 of $86.42");

    await user.click(screen.getByRole("button", { name: "Save split" }));
    const lines = [
      { categoryId: "cat-groceries", amountCents: 5000 },
      { categoryId: "cat-household", amountCents: 3642 },
    ];
    await waitFor(() => expect(listRow()?.splits).toEqual(lines));
    expect(requests.find((r) => r.method === "PUT")).toEqual({ method: "PUT", path: "/v1/transactions/txn-cub/splits", body: { splits: lines } });
    await act(async () => reply.resolve({ status: 200, body: { ...byId("txn-cub"), splits: lines } }));
    expect(await screen.findByText("Split saved: Groceries $50.00 / Household $36.42.")).toBeInTheDocument();
    expect(done).toHaveBeenCalledOnce();
  });

  it("over the total: the balance says so and Save sends nothing", async () => {
    const { requests, done } = setup("txn-cub");
    const user = userEvent.setup();
    await screen.findByRole("heading", { name: "Cub Foods" });
    await pickLine(user, 2, "Household");
    await user.clear(amount(2));
    await user.type(amount(2), "1");
    expect(status()).toHaveTextContent("$1.00 over · lines add up to $87.42");
    await user.click(screen.getByRole("button", { name: "Save split" }));
    expect(status()).toHaveTextContent("$1.00 over");
    expect(requests.some((r) => r.method === "PUT")).toBe(false);
    expect(done).not.toHaveBeenCalled();
  });

  it("a line without a category or amount is marked; nothing is sent", async () => {
    const { requests } = setup("txn-cub");
    const user = userEvent.setup();
    await screen.findByRole("heading", { name: "Cub Foods" });
    await user.click(screen.getByRole("button", { name: "Save split" }));
    expect(screen.getByText("Choose a category")).toBeInTheDocument();
    expect(status()).toHaveTextContent("Choose a category for line 2");
    await pickLine(user, 2, "Household");
    await user.clear(amount(2));
    await user.type(amount(2), "abc");
    await user.click(screen.getByRole("button", { name: "Save split" }));
    expect(status()).toHaveTextContent("Enter an amount like 25.99.");
    expect(amount(2)).toHaveAttribute("aria-invalid", "true");
    expect(requests.some((r) => r.method === "PUT")).toBe(false);
  });

  it("the server's split_mismatch is said by the balance and the row goes back", async () => {
    const message = "Split lines add up to $86.42 but the transaction is $90.00";
    const { listRow, done } = setup("txn-cub", (method) => (method === "PUT" ? { status: 400, body: { code: "split_mismatch", message, field: null } } : undefined));
    const user = userEvent.setup();
    await screen.findByRole("heading", { name: "Cub Foods" });
    await pickLine(user, 2, "Household");
    await user.click(screen.getByRole("button", { name: "Save split" }));
    await waitFor(() => expect(status()).toHaveTextContent(message));
    expect(listRow()).toEqual(byId("txn-cub"));
    expect(done).not.toHaveBeenCalled();
  });

  it("a failed save puts the row back and says why", async () => {
    const { listRow, done } = setup("txn-cub", (method) => (method === "PUT" ? { status: 500, body: { code: "internal", message: "boom", field: null } } : undefined));
    const user = userEvent.setup();
    await screen.findByRole("heading", { name: "Cub Foods" });
    await pickLine(user, 2, "Household");
    await user.click(screen.getByRole("button", { name: "Save split" }));
    expect(await screen.findByText("Something went wrong. Try again.")).toBeInTheDocument();
    expect(listRow()).toEqual(byId("txn-cub"));
    expect(done).not.toHaveBeenCalled();
  });

  it("Add split line gets what's left; removing a line gives its amount back to the auto line", async () => {
    setup("txn-cub");
    const user = userEvent.setup();
    await screen.findByRole("heading", { name: "Cub Foods" });
    await user.clear(amount(1));
    await user.type(amount(1), "40");
    await user.clear(amount(2));
    await user.type(amount(2), "20");
    await user.click(screen.getByRole("button", { name: "Add split line" }));
    expect(amount(3)).toHaveValue("26.42");
    await user.click(screen.getByRole("button", { name: "Remove line 2, Choose category" }));
    expect(screen.getByRole("textbox", { name: "Amount for line 2" })).toHaveValue("46.42");
  });

  it("Remove split on a split row: sends no lines, closes, and Undo puts the lines back", async () => {
    const target = byId("txn-target");
    const { requests, done } = setup("txn-target", (method, path, body) => {
      if (method === "PUT") return { status: 200, body: { ...target, splits: (body as { splits: unknown[] }).splits } };
      if (method === "POST" && path === "/v1/transactions/restore") return { status: 200, body: { restored: 1, skipped: 0, items: [{ ...target, splits: [] }] } };
      return undefined;
    });
    const user = userEvent.setup();
    await screen.findByRole("heading", { name: "Target" });
    expect(screen.queryByRole("textbox", { name: "Amount for line 1" })).not.toHaveFocus();
    await user.click(screen.getByRole("button", { name: "Remove split" }));
    expect(await screen.findByText("Split removed.")).toBeInTheDocument();
    expect(requests.find((r) => r.method === "PUT")?.body).toEqual({ splits: [] });
    expect(done).toHaveBeenCalledOnce();
    await user.click(screen.getByRole("button", { name: "Undo" }));
    await waitFor(() => expect(requests.filter((r) => r.method === "PUT").at(-1)?.body).toEqual({ splits: target.splits }));
  });
});
