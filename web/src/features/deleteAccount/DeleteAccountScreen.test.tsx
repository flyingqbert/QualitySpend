import { render, screen, within } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { DeleteAccountScreen } from "./DeleteAccountScreen";
import { DELETE_ACCOUNT_PAGE as T, SUPPORT_EMAIL } from "./strings";

/** The public deletion page: every section a Play reviewer looks for, the sign-in route and the support address. */
describe("DeleteAccountScreen", () => {
  it("names the app and has one page heading", () => {
    render(<DeleteAccountScreen />);
    expect(screen.getByRole("heading", { level: 1, name: T.title })).toBeTruthy();
    expect(screen.getByText("QualitySpend")).toBeTruthy();
  });

  it("lists the in-app steps in order", () => {
    render(<DeleteAccountScreen />);
    const section = screen.getByRole("region", { name: T.inAppTitle });
    expect(within(section).getAllByRole("listitem").map((li) => li.textContent)).toEqual([...T.inAppSteps]);
  });

  it("sends web users to sign in", () => {
    render(<DeleteAccountScreen />);
    expect(screen.getByRole("link", { name: T.signIn }).getAttribute("href")).toMatch(/^\/sign-in\/?$/);
  });

  it("says what's deleted and what's kept", () => {
    render(<DeleteAccountScreen />);
    for (const name of [T.deletedTitle, T.keptTitle]) expect(screen.getByRole("region", { name })).toBeTruthy();
    expect(screen.getByText(T.kept[0])).toBeTruthy();
  });

  it("gives the support address as a mail link", () => {
    render(<DeleteAccountScreen />);
    const link = screen.getByRole("link", { name: SUPPORT_EMAIL });
    expect(link.getAttribute("href")).toMatch(new RegExp(`^mailto:${SUPPORT_EMAIL}\\?subject=`));
  });
});
