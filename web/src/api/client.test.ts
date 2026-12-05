// @vitest-environment node
import { describe, expect, it, vi } from "vitest";
import { call, createApiClient, type ApiClientOptions, type TokenSource } from "./client";

const device = { id: "3f1c2d9e-0000-4000-8000-000000000001", name: "Chrome on Mac", timeZone: "America/Chicago" };
const json = (status: number, body: unknown) => new Response(JSON.stringify(body), { status, headers: { "content-type": "application/json" } });
const devices = [{ id: "d1", displayName: "Chrome on Mac", platform: "web", lastActiveAt: "2026-11-28T20:59:00Z", current: true }];

/** A token source whose refresh hands out a new token, counting refreshes. */
function tokens(): TokenSource & { refreshes: number } {
  let version = 1;
  const t = {
    refreshes: 0,
    async getToken(force: boolean) {
      if (force) {
        t.refreshes++;
        await new Promise((r) => setTimeout(r, 5));
        version++;
      }
      return `token-${version}`;
    },
  };
  return t;
}

function setup(server: (req: Request) => Response | Promise<Response>, src: TokenSource = tokens()) {
  const seen: Request[] = [];
  const onSessionEnded = vi.fn();
  const onUpgradeRequired = vi.fn();
  const options: ApiClientOptions = {
    baseUrl: "http://localhost:8080/",
    tokens: src,
    device,
    version: "0.1.0+abc1234",
    onSessionEnded,
    onUpgradeRequired,
    fetch: async (req) => {
      seen.push(req);
      return server(req);
    },
  };
  return { api: createApiClient(options), seen, onSessionEnded, onUpgradeRequired };
}

describe("headers", () => {
  it("sends the bearer token and every web header, nothing per call", async () => {
    const { api, seen } = setup(() => json(200, devices));
    const r = await call(api.GET("/v1/devices"));
    expect(r).toEqual({ ok: true, value: devices });
    const h = seen[0]!.headers;
    expect(seen[0]!.url).toBe("http://localhost:8080/v1/devices");
    expect(h.get("authorization")).toBe("Bearer token-1");
    expect(h.get("x-device-id")).toBe(device.id);
    expect(h.get("x-device-name")).toBe("Chrome on Mac");
    expect(h.get("x-device-platform")).toBe("web");
    expect(h.get("x-client-platform")).toBe("web");
    expect(h.get("x-client-version")).toBe("0.1.0+abc1234");
    expect(h.get("x-time-zone")).toBe("America/Chicago");
  });
});

describe("401 handling", () => {
  it("N parallel 401s cause one refresh, and each request is retried once with the new token", async () => {
    const src = tokens();
    const { api, seen, onSessionEnded } = setup(
      (req) => (req.headers.get("authorization") === "Bearer token-1" ? json(401, { code: "unauthorized", message: "expired", field: null }) : json(200, devices)),
      src,
    );
    const results = await Promise.all(Array.from({ length: 5 }, () => call(api.GET("/v1/devices"))));
    expect(results.every((r) => r.ok)).toBe(true);
    expect(src.refreshes).toBe(1);
    expect(seen).toHaveLength(10);
    expect(seen.slice(5).every((r) => r.headers.get("authorization") === "Bearer token-2")).toBe(true);
    expect(onSessionEnded).not.toHaveBeenCalled();
  });

  it("a request sent before a finished refresh retries without refreshing again", async () => {
    const src = tokens();
    let first = true;
    const { api } = setup(async (req) => {
      if (req.headers.get("authorization") !== "Bearer token-1") return json(200, devices);
      if (first) {
        first = false;
        return json(401, { code: "unauthorized", message: "expired", field: null });
      }
      await new Promise((r) => setTimeout(r, 30)); // arrives after the refresh is done
      return json(401, { code: "unauthorized", message: "expired", field: null });
    }, src);
    const [a, b] = await Promise.all([call(api.GET("/v1/devices")), call(api.GET("/v1/me"))]);
    expect(a.ok && b.ok).toBe(true);
    expect(src.refreshes).toBe(1);
  });

  it("device_signed_out causes zero refreshes and one sign-out", async () => {
    const src = tokens();
    const { api, seen, onSessionEnded } = setup(() => json(401, { code: "device_signed_out", message: "signed out", field: null }), src);
    const results = await Promise.all(Array.from({ length: 4 }, () => call(api.GET("/v1/devices"))));
    expect(src.refreshes).toBe(0);
    expect(seen).toHaveLength(4);
    expect(onSessionEnded).toHaveBeenCalledTimes(1);
    expect(onSessionEnded.mock.calls[0]![0]).toMatchObject({ kind: "device_signed_out", message: "This device was signed out. Sign in again." });
    expect(results.every((r) => !r.ok && r.error.kind === "device_signed_out")).toBe(true);
  });

  it("account_deleted ends the session without a refresh", async () => {
    const src = tokens();
    const { api, onSessionEnded } = setup(() => json(401, { code: "account_deleted", message: "gone", field: null }), src);
    await call(api.GET("/v1/me"));
    expect(src.refreshes).toBe(0);
    expect(onSessionEnded).toHaveBeenCalledWith(expect.objectContaining({ kind: "account_deleted" }));
  });

  it("403 not_invited ends the session without a refresh; another 403 doesn't", async () => {
    const src = tokens();
    const { api, onSessionEnded } = setup(() => json(403, { code: "not_invited", message: "no", field: null }), src);
    await call(api.GET("/v1/me"));
    expect(src.refreshes).toBe(0);
    expect(onSessionEnded).toHaveBeenCalledWith(expect.objectContaining({ kind: "not_invited" }));

    const other = setup(() => json(403, { code: "forbidden", message: "no", field: null }), tokens());
    await call(other.api.GET("/v1/me"));
    expect(other.onSessionEnded).not.toHaveBeenCalled();
  });

  it("unauthorized again after the retry ends the session once, with one refresh", async () => {
    const src = tokens();
    const { api, seen, onSessionEnded } = setup(() => json(401, { code: "unauthorized", message: "nope", field: null }), src);
    const results = await Promise.all([call(api.GET("/v1/me")), call(api.GET("/v1/devices"))]);
    expect(src.refreshes).toBe(1);
    expect(seen).toHaveLength(4);
    expect(onSessionEnded).toHaveBeenCalledTimes(1);
    expect(onSessionEnded.mock.calls[0]![0]).toMatchObject({ kind: "unauthorized" });
    expect(results.every((r) => !r.ok && r.error.kind === "unauthorized")).toBe(true);
  });

  it("a mutation's body is sent again on the retry", async () => {
    const bodies: string[] = [];
    const { api } = setup(async (req) => {
      bodies.push(await req.text());
      return req.headers.get("authorization") === "Bearer token-1" ? json(401, { code: "unauthorized", message: "", field: null }) : json(200, { id: "c1" });
    });
    const r = await call(api.POST("/v1/labels", { body: { name: "Trip" } }));
    expect(r.ok).toBe(true);
    expect(bodies).toEqual(['{"name":"Trip"}', '{"name":"Trip"}']);
  });
});

describe("errors", () => {
  it("426 shows the upgrade banner and maps to upgrade_required", async () => {
    const { api, onUpgradeRequired } = setup(() => json(426, { code: "upgrade_required", message: "old", field: null }));
    const r = await call(api.GET("/v1/me"));
    expect(onUpgradeRequired).toHaveBeenCalledTimes(1);
    expect(r).toMatchObject({ ok: false, error: { kind: "upgrade_required" } });
  });

  it("a network failure is offline, with the read and write words from :shared", async () => {
    const { api } = setup(() => {
      throw new TypeError("Failed to fetch");
    });
    const r = await call(api.GET("/v1/me"));
    expect(r).toEqual({ ok: false, error: { kind: "offline", readMessage: "You're offline. Try again.", message: "You're offline. Changes weren't saved." } });
  });

  it("a request slower than the timeout is offline", async () => {
    const seenSignals: AbortSignal[] = [];
    const src = tokens();
    const api = createApiClient({
      baseUrl: "http://localhost:8080",
      tokens: src,
      device,
      version: "0.1.0",
      onSessionEnded: () => {},
      onUpgradeRequired: () => {},
      timeoutMs: 20,
      fetch: (req) =>
        new Promise((_, reject) => {
          seenSignals.push(req.signal);
          req.signal.addEventListener("abort", () => reject(req.signal.reason));
        }),
    });
    const r = await call(api.GET("/v1/me"));
    expect(r).toMatchObject({ ok: false, error: { kind: "offline" } });
    expect(seenSignals[0]!.aborted).toBe(true);
  });

  it("a validation error keeps the server's words and field", async () => {
    const { api } = setup(() => json(400, { code: "bad_request", message: "Goal must be more than $0", field: "goalCents" }));
    const r = await call(api.GET("/v1/me"));
    expect(r).toEqual({ ok: false, error: { kind: "validation", message: "Goal must be more than $0", readMessage: "Goal must be more than $0", field: "goalCents" } });
  });
});
