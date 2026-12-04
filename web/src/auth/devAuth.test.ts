import { describe, expect, it } from "vitest";
import { isLocalApiBase } from "@/config";
import { cleanDevUser, devTokens, readDevSession, writeDevSession } from "./devAuth";

describe("dev user", () => {
  it("cleans names like Android", () => {
    expect(cleanDevUser("  Matt ")).toBe("matt");
    expect(cleanDevUser("Kelly H.")).toBe("kelly-h-");
    expect(cleanDevUser("   ")).toBe("matt");
  });

  it("only talks to a local API", () => {
    expect(isLocalApiBase("http://localhost:8080")).toBe(true);
    expect(isLocalApiBase("http://127.0.0.1:8080")).toBe(true);
    expect(isLocalApiBase("http://api.localhost:8080")).toBe(true);
    expect(isLocalApiBase("https://api.qualityspend.com")).toBe(false);
    expect(isLocalApiBase("http://localhost.evil.com")).toBe(false);
    expect(isLocalApiBase("not a url")).toBe(false);

    sessionStorage.clear();
    expect(writeDevSession("matt", "https://api.qualityspend.com")).toBeNull();
    expect(readDevSession()).toBeNull();
    expect(writeDevSession("Matt", "http://localhost:8080/")).toEqual({ user: "matt", apiBase: "http://localhost:8080" });
    expect(readDevSession()).toEqual({ user: "matt", apiBase: "http://localhost:8080" });
    // A tampered server address in storage is ignored.
    sessionStorage.setItem("qs.devApiBase", "https://api.qualityspend.com");
    expect(readDevSession()).toBeNull();
  });

  it("signs in as Bearer dev-<name>", async () => {
    expect(await devTokens("matt").getToken(true)).toBe("dev-matt");
  });
});
