import { act, fireEvent, render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { fakeIdentity } from "../../../test/fakeIdentity";
import { EMAIL_FOR_SIGN_IN_KEY, SignInError } from "@/auth/identity";
import { IdentitySignIn } from "./IdentitySignIn";

/**
 * Google, Apple and email sign-in against a fake identity provider (the Firebase web app isn't registered yet): the
 * buttons, a failure's words, a silent cancel, the email sheet with its resend cooldown, and an email link finished on
 * arrival (address known here, or asked for).
 */

const router = vi.hoisted(() => ({ replace: vi.fn() }));
vi.mock("next/navigation", () => ({ useRouter: () => router }));

async function setup(fake = fakeIdentity()) {
  await act(async () => {
    render(<IdentitySignIn identity={fake.identity} />);
  });
  return fake;
}

afterEach(() => vi.useRealTimers());

beforeEach(() => {
  localStorage.clear();
  router.replace.mockClear();
  window.history.replaceState(null, "", "/sign-in/");
});

describe("IdentitySignIn", () => {
  it("says what continuing agrees to and links the Terms of Use and Privacy Policy", async () => {
    await setup();
    expect(screen.getByText("By continuing you agree to the Terms of Use and Privacy Policy.")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Terms of Use" })).toHaveAttribute("href", "/terms/");
    expect(screen.getByRole("link", { name: "Privacy Policy" })).toHaveAttribute("href", "/privacy/");
  });

  it("offers Apple, Google and email, and signs in with the one clicked", async () => {
    const fake = await setup();
    expect(screen.getAllByRole("button").map((b) => b.textContent)).toEqual(["Continue with Apple", "Continue with Google", "Continue with email"]);
    expect(screen.getByText("Same account on phone and web")).toBeInTheDocument();
    await userEvent.click(screen.getByRole("button", { name: "Continue with Google" }));
    expect(fake.identity.signInWithProvider).toHaveBeenCalledWith("google");
    await userEvent.click(screen.getByRole("button", { name: "Continue with Apple" }));
    expect(fake.identity.signInWithProvider).toHaveBeenLastCalledWith("apple");
  });

  it("a failure says why (an alert, in ink with an icon); a closed popup says nothing", async () => {
    const fake = await setup();
    fake.fail("signInWithProvider", new SignInError("Couldn't sign in with Apple. Try again."));
    await userEvent.click(screen.getByRole("button", { name: "Continue with Apple" }));
    const alert = screen.getByRole("alert");
    expect(alert).toHaveAttribute("aria-live", "assertive");
    expect(alert).toHaveTextContent("Couldn't sign in with Apple. Try again.");
    expect(alert.querySelector("p")).toHaveClass("error");
    expect(alert.querySelector("svg")).not.toBeNull();
    fake.fail("signInWithProvider", new SignInError("Cancelled", true));
    await userEvent.click(screen.getByRole("button", { name: "Continue with Google" }));
    expect(screen.getByRole("alert")).toHaveTextContent("");
    expect(screen.getByRole("button", { name: "Continue with Google" })).toBeEnabled();
  });

  it("while a popup is open the other buttons wait", async () => {
    const fake = fakeIdentity();
    let finish!: () => void;
    fake.identity.signInWithProvider.mockImplementationOnce(() => new Promise<void>((r) => (finish = r)));
    await setup(fake);
    await userEvent.click(screen.getByRole("button", { name: "Continue with Google" }));
    expect(screen.getByRole("button", { name: /Opening Google…/ })).toHaveAttribute("aria-busy", "true");
    expect(screen.getByRole("button", { name: "Continue with Apple" })).toBeDisabled();
    expect(screen.getByRole("button", { name: "Continue with email" })).toBeDisabled();
    await act(async () => finish());
    expect(screen.getByRole("button", { name: "Continue with Apple" })).toBeEnabled();
  });

  it("a failed redirect sign-in says so on the way back", async () => {
    const fake = fakeIdentity();
    fake.fail("completeRedirect", new SignInError("Couldn't sign in with Google. Try again."));
    await setup(fake);
    expect(screen.getByRole("alert")).toHaveTextContent("Couldn't sign in with Google. Try again.");
  });

  it("email: checks the address, sends the link back to /sign-in/, remembers the address, then counts down to Resend", async () => {
    // Only setTimeout is faked (the countdown's clock). fireEvent, not user-event: Testing Library's async wrapper waits
    // on a real setTimeout.
    vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout"] });
    const fake = await setup();
    const click = (el: HTMLElement) => act(async () => void fireEvent.click(el));
    const type = (el: HTMLElement, value: string) => act(async () => void fireEvent.change(el, { target: { value } }));
    await click(screen.getByRole("button", { name: "Continue with email" }));
    const sheet = screen.getByRole("dialog", { name: "Continue with email" });
    await type(within(sheet).getByRole("textbox", { name: "Email address" }), "matt@example");
    await click(within(sheet).getByRole("button", { name: "Send sign-in link" }));
    expect(within(sheet).getByText("Enter a valid email address.")).toBeInTheDocument();
    expect(fake.identity.sendEmailLink).not.toHaveBeenCalled();

    await type(within(sheet).getByRole("textbox", { name: "Email address" }), "matt@example.com");
    await act(async () => void fireEvent.submit(within(sheet).getByRole("textbox", { name: "Email address" }).closest("form")!));
    expect(fake.identity.sendEmailLink).toHaveBeenCalledWith("matt@example.com", "http://localhost:3000/sign-in/");
    const sent = screen.getByRole("dialog", { name: "Check your email" });
    expect(within(sent).getByRole("status")).toHaveTextContent("We sent a link to matt@example.com. Open it in this browser to finish signing in.");
    expect(localStorage.getItem(EMAIL_FOR_SIGN_IN_KEY)).toBe("matt@example.com");
    expect(within(sent).getByText("Resend in 0:30")).toBeVisible();
    expect(within(sent).queryByRole("button", { name: /Resend/ })).toBeNull();

    await act(async () => void vi.advanceTimersByTime(1000));
    expect(within(sent).getByText("Resend in 0:29")).toBeVisible();
    for (let i = 0; i < 29; i++) await act(async () => void vi.advanceTimersByTime(1000));
    await click(within(sent).getByRole("button", { name: "Resend link" }));
    expect(fake.identity.sendEmailLink).toHaveBeenCalledTimes(2);
    expect(within(sent).getByText("Resend in 0:30")).toBeVisible();
    await click(within(sent).getByRole("button", { name: "Use a different email" }));
    expect(screen.getByRole("dialog", { name: "Continue with email" })).toBeInTheDocument();
  });

  it("email: a failed send says why and stays on the form", async () => {
    const fake = await setup();
    fake.fail("sendEmailLink", new SignInError("Couldn't send the link. Try again."));
    await userEvent.click(screen.getByRole("button", { name: "Continue with email" }));
    const sheet = screen.getByRole("dialog", { name: "Continue with email" });
    await userEvent.type(within(sheet).getByRole("textbox", { name: "Email address" }), "matt@example.com{Enter}");
    expect(within(sheet).getByText("Couldn't send the link. Try again.")).toBeInTheDocument();
    expect(localStorage.getItem(EMAIL_FOR_SIGN_IN_KEY)).toBeNull();
  });

  it("an email link opened in the browser that asked for it finishes at once and forgets the address", async () => {
    localStorage.setItem(EMAIL_FOR_SIGN_IN_KEY, "matt@example.com");
    window.history.replaceState(null, "", "/sign-in/?apiKey=k&oobCode=abc&mode=signIn");
    const fake = await setup();
    expect(fake.identity.completeEmailLink).toHaveBeenCalledWith("matt@example.com", "http://localhost:3000/sign-in/?apiKey=k&oobCode=abc&mode=signIn");
    expect(localStorage.getItem(EMAIL_FOR_SIGN_IN_KEY)).toBeNull();
  });

  it("an email link opened elsewhere asks for the address; a spent link says so and clears the URL", async () => {
    window.history.replaceState(null, "", "/sign-in/?apiKey=k&oobCode=abc&mode=signIn");
    const fake = fakeIdentity();
    fake.fail("completeEmailLink", new SignInError("That link has expired or was already used. Send a new one."));
    await setup(fake);
    expect(screen.getByRole("heading", { name: "Finish signing in" })).toBeInTheDocument();
    await userEvent.type(screen.getByRole("textbox", { name: "Email address" }), "kelly@example.com{Enter}");
    expect(fake.identity.completeEmailLink).toHaveBeenCalledWith("kelly@example.com", expect.stringContaining("oobCode=abc"));
    expect(screen.getByRole("alert")).toHaveTextContent("That link has expired or was already used. Send a new one.");
    expect(router.replace).toHaveBeenCalledWith("/sign-in/");
    expect(screen.getByRole("button", { name: "Continue with email" })).toBeInTheDocument();
  });
});
