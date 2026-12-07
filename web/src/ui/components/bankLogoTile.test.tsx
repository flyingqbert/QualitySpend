import { fireEvent, render } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import golden from "../../../test/golden/accounts.json";
import { BankLogoBase, BankLogoTile } from "./BankLogoTile";

/**
 * BankLogoTile (design/bank-logos/plan.md §2.2, §3.1, §9): a plain decorative `<img alt="">` at the versioned URL on the
 * shared plate color; the fallback in the same footprint while it loads, when there's no logo, and after an error
 * (silently: no message, no retry UI).
 */

const tinted = golden.bankLogos.find((c) => c.bankLogo && !c.bankLogo.hairline)!.bankLogo!;
const plain = golden.bankLogos.find((c) => c.bankLogo?.hairline)!.bankLogo!;
const FALLBACK = <span data-testid="fallback" />;

const renderTile = (logo: typeof tinted | null, size: "row" | "card" = "row", base = "https://qs.test") =>
  render(
    <BankLogoBase.Provider value={base}>
      <BankLogoTile logo={logo} size={size} fallback={FALLBACK} />
    </BankLogoBase.Provider>,
  );

const slot = (c: HTMLElement) => c.querySelector("[data-bank-logo]")!;

describe("BankLogoTile", () => {
  it("no logo: only the fallback, no image, no request", () => {
    const { container, getByTestId } = renderTile(null);
    expect(getByTestId("fallback")).toBeInTheDocument();
    expect(container.querySelector("img")).toBeNull();
    expect(slot(container)).toHaveAttribute("data-bank-logo", "none");
  });

  it("loading: the fallback shows; the image is decorative, at the versioned URL on the API base, on its plate", () => {
    const { container, getByTestId } = renderTile(tinted);
    const img = container.querySelector("img")!;
    expect(img).toHaveAttribute("src", `https://qs.test${tinted.url}`);
    expect(img).toHaveAttribute("alt", "");
    expect(img).toHaveAttribute("width", "20");
    expect(img.parentElement).toHaveStyle({ backgroundColor: tinted.tile });
    expect(getByTestId("fallback")).toBeInTheDocument();
    expect(slot(container)).toHaveAttribute("data-bank-logo", "loading");
    expect(slot(container)).toHaveAttribute("aria-hidden", "true");
  });

  it("loaded: the logo replaces the fallback in the same slot", () => {
    const { container, queryByTestId } = renderTile(tinted, "card");
    fireEvent.load(container.querySelector("img")!);
    expect(queryByTestId("fallback")).toBeNull();
    expect(slot(container)).toHaveAttribute("data-bank-logo", "loaded");
    expect(container.querySelector("img")).toHaveAttribute("width", "28");
  });

  it("a plate without a brand color gets the hairline; a tinted one doesn't", () => {
    const a = renderTile(plain);
    const b = renderTile(tinted);
    expect(a.container.querySelector("img")!.parentElement!.className).toMatch(/hairline/);
    expect(b.container.querySelector("img")!.parentElement!.className).not.toMatch(/hairline/);
  });

  it("an error: back to the fallback silently, the image gone; a new version tries again", () => {
    const { container, getByTestId, rerender } = renderTile(tinted);
    fireEvent.error(container.querySelector("img")!);
    expect(getByTestId("fallback")).toBeInTheDocument();
    expect(container.querySelector("img")).toBeNull();
    expect(slot(container)).toHaveAttribute("data-bank-logo", "failed");
    expect(container.textContent).toBe("");
    const next = { ...tinted, url: tinted.url.replace(/v=.*/, "v=0000000000000001") };
    rerender(
      <BankLogoBase.Provider value="https://qs.test">
        <BankLogoTile logo={next} size="row" fallback={FALLBACK} />
      </BankLogoBase.Provider>,
    );
    expect(container.querySelector("img")).toHaveAttribute("src", `https://qs.test${next.url}`);
  });
});
