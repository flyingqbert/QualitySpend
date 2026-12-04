import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { clearLink, storeLink, takeLink } from "./plaidLink";
import { PLAID_LINK_SCRIPT, PLAID_SCRIPT_TIMEOUT_MS } from "./plaidScript";

/** A fresh module each time: the loader keeps its one script promise for the page's life. */
const fresh = async () => {
  vi.resetModules();
  return (await import("./plaidScript")).loadPlaidLink;
};

const scripts = () => [...document.querySelectorAll(`script[src="${PLAID_LINK_SCRIPT}"]`)] as HTMLScriptElement[];

describe("loadPlaidLink", () => {
  beforeEach(() => vi.useFakeTimers());
  afterEach(() => {
    vi.useRealTimers();
    scripts().forEach((s) => s.remove());
    delete window.Plaid;
  });

  it("gives up on a hung CDN request after the timeout, removes the tag, and the next attempt adds it again", async () => {
    const loadPlaidLink = await fresh();
    const first = loadPlaidLink();
    const rejected = expect(first).rejects.toThrow("took too long");
    expect(scripts()).toHaveLength(1);
    await vi.advanceTimersByTimeAsync(PLAID_SCRIPT_TIMEOUT_MS - 1);
    expect(scripts()).toHaveLength(1);
    await vi.advanceTimersByTimeAsync(1);
    await rejected;
    expect(scripts()).toHaveLength(0);

    const second = loadPlaidLink();
    expect(scripts()).toHaveLength(1);
    window.Plaid = { create: vi.fn() };
    scripts()[0]!.dispatchEvent(new Event("load"));
    await expect(second).resolves.toBe(window.Plaid);
  });

  it("a script error rejects at once and lets the next attempt retry", async () => {
    const loadPlaidLink = await fresh();
    const first = loadPlaidLink();
    scripts()[0]!.dispatchEvent(new Event("error"));
    await expect(first).rejects.toThrow("didn't load");
    expect(scripts()).toHaveLength(0);
    void loadPlaidLink().catch(() => undefined);
    expect(scripts()).toHaveLength(1);
  });
});

describe("the stored link", () => {
  it("is read once: takeLink removes it", () => {
    storeLink({ linkToken: "link-sandbox-x", fixItemId: "item-1" });
    expect(takeLink()).toEqual({ linkToken: "link-sandbox-x", fixItemId: "item-1" });
    expect(sessionStorage.length).toBe(0);
    expect(takeLink()).toBeNull();
  });
  it("clearLink removes it", () => {
    storeLink({ linkToken: "link-sandbox-y", fixItemId: null });
    clearLink();
    expect(takeLink()).toBeNull();
  });
});
