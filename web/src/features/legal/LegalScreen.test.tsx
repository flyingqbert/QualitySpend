import { render, screen, within } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { LegalScreen } from "./LegalScreen";
import { loadLegal } from "./load";
import { parseLegal } from "./markdown";

describe("parseLegal", () => {
  it("reads headings, paragraphs across lines, bullets and tables (dropping the divider row)", () => {
    const md = "# T\n\nOne\ntwo\n\n## H\n- a\n- b\n\n| X | Y |\n| --- | --- |\n| 1 | 2 |\n";
    expect(parseLegal(md)).toEqual([
      { kind: "h1", text: "T" },
      { kind: "p", text: "One two" },
      { kind: "h2", text: "H" },
      { kind: "ul", items: ["a", "b"] },
      { kind: "table", header: ["X", "Y"], rows: [["1", "2"]] },
    ]);
  });
});

describe.each(["terms", "privacy"] as const)("the %s page", (name) => {
  const md = loadLegal(name);

  it("has one page heading, a date and no unfilled [blanks]", () => {
    render(<LegalScreen markdown={md} />);
    expect(screen.getAllByRole("heading", { level: 1 })).toHaveLength(1);
    expect(md).toMatch(/^Last updated: [A-Z][a-z]+ \d{1,2}, \d{4}$/m);
    expect(md.replace(/\[[^\]]+\]\([^)]+\)/g, "")).not.toMatch(/\[[^\]]*\]/);
  });

  it("names the operator and the support address as a mail link", () => {
    render(<LegalScreen markdown={md} />);
    expect(md).toContain("Channel Q LLC");
    const mail = screen.getAllByRole("link", { name: "support@channelqdevelopment.com" })[0];
    expect(mail?.getAttribute("href")).toBe("mailto:support@channelqdevelopment.com");
  });

  it("renders bold as strong text, not asterisks", () => {
    const { container } = render(<LegalScreen markdown={md} />);
    expect(container.textContent).not.toContain("**");
    expect(container.querySelector("strong")).toBeTruthy();
  });
});

it("the privacy table lists each provider as a row header", () => {
  render(<LegalScreen markdown={loadLegal("privacy")} />);
  const table = screen.getByRole("table");
  expect(within(table).getAllByRole("rowheader").map((c) => c.textContent)).toEqual([
    "Plaid Inc.", "Google Firebase", "Google Cloud", "Apple",
  ]);
});
