import { testQueryClient } from "@/test/render";
import { QueryClientProvider } from "@tanstack/react-query";
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { BackendError } from "@/lib/api-client";
import { continueWithGoogle, pendingGoogleSignIn, signInWithGoogle, signUpWithGoogle } from "./api";
import { GoogleWelcome } from "./welcome";

vi.mock("./api", async (importOriginal) => ({
  ...(await importOriginal<typeof import("./api")>()),
  continueWithGoogle: vi.fn(),
  pendingGoogleSignIn: vi.fn(),
  signInWithGoogle: vi.fn(),
  signUpWithGoogle: vi.fn(),
}));

const TERMS = "Confirm you're 18 or older and agree to the Terms and Privacy Policy.";
const LINK = "00000000-0000-4000-8000-0000000000aa";
const onDone = vi.fn();
const user = {
  id: "00000000-0000-4000-8000-000000000001",
  username: "casey",
  hue: 2,
  role: "PLAYER" as const,
};

function renderWelcome() {
  render(
    <QueryClientProvider client={testQueryClient()}>
      <GoogleWelcome linkToken={LINK} onDone={onDone} />
    </QueryClientProvider>,
  );
}

const REQUESTED =
  "Request sent: once the admin lets you in, continue with Google again to sign in.";

beforeEach(() => {
  vi.resetAllMocks();
  onDone.mockResolvedValue(undefined);
});

describe("Google welcome", () => {
  it("names a new account with the suggested username and sends the terms answer to the server", async () => {
    vi.mocked(pendingGoogleSignIn).mockResolvedValue({
      kind: "signUp",
      email: "casey@example.com",
      suggestedUsername: "casey",
      admin: false,
    });
    vi.mocked(signUpWithGoogle)
      .mockRejectedValueOnce(new BackendError("terms", 400, "terms_required", TERMS))
      .mockResolvedValueOnce({ kind: "requested", message: REQUESTED });
    renderWelcome();
    expect(
      await screen.findByText(/Signed in with Google as casey@example.com/),
    ).toBeInTheDocument();
    expect(screen.getByLabelText("Username")).toHaveValue("casey");
    expect(screen.getAllByRole("link", { name: "Terms" })[0]).toHaveAttribute("href", "/terms");

    fireEvent.click(screen.getByRole("button", { name: "Ask to join" }));
    expect(await screen.findByText(TERMS)).toBeInTheDocument();
    expect(signUpWithGoogle).toHaveBeenLastCalledWith("casey", false, LINK);

    fireEvent.click(screen.getByRole("checkbox"));
    fireEvent.change(screen.getByLabelText("Username"), { target: { value: " Casey_Q " } });
    fireEvent.click(screen.getByRole("button", { name: "Ask to join" }));
    // Joining needs the admin's approval: the page says what the server said, and nobody is signed in.
    expect(await screen.findByRole("status")).toHaveTextContent(REQUESTED);
    expect(screen.getByRole("heading", { name: "Request sent" })).toBeInTheDocument();
    expect(signUpWithGoogle).toHaveBeenLastCalledWith("casey_q", true, LINK);
    expect(onDone).not.toHaveBeenCalled();
  });

  it("creates and signs in an admin's account straight away", async () => {
    vi.mocked(pendingGoogleSignIn).mockResolvedValue({
      kind: "signUp",
      email: "admin@example.com",
      suggestedUsername: "boss",
      admin: true,
    });
    vi.mocked(signUpWithGoogle).mockResolvedValue({ kind: "signedIn", user });
    renderWelcome();
    fireEvent.click(await screen.findByRole("checkbox"));
    fireEvent.click(screen.getByRole("button", { name: "Create account" }));
    await waitFor(() => expect(onDone).toHaveBeenCalledWith(user));
  });

  it("signs a returning account in from here, once, and hands over to the app", async () => {
    vi.mocked(pendingGoogleSignIn).mockResolvedValue({ kind: "signIn" });
    vi.mocked(signInWithGoogle).mockResolvedValue(user);
    renderWelcome();
    await waitFor(() => expect(onDone).toHaveBeenCalledWith(user));
    expect(signInWithGoogle).toHaveBeenCalledTimes(1);
  });

  it("says why a returning sign-in was refused, with Google to try again", async () => {
    vi.mocked(pendingGoogleSignIn).mockResolvedValue({ kind: "signIn" });
    vi.mocked(signInWithGoogle).mockRejectedValue(
      new BackendError(
        "Gone",
        410,
        "sign_in_expired",
        "Your Google sign-in timed out. Continue with Google again.",
      ),
    );
    renderWelcome();
    expect(
      await screen.findByText("Your Google sign-in timed out. Continue with Google again."),
    ).toBeInTheDocument();
    expect(onDone).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole("button", { name: "Continue with Google" }));
    expect(continueWithGoogle).toHaveBeenCalled();
  });

  it("shows the server's reason when sign-in failed, with Google to try again", async () => {
    vi.mocked(pendingGoogleSignIn).mockResolvedValue({
      kind: "failed",
      message: "This account is frozen. Talk to the admin.",
    });
    renderWelcome();
    expect(
      await screen.findByText("This account is frozen. Talk to the admin."),
    ).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Continue with Google" }));
    expect(continueWithGoogle).toHaveBeenCalled();
  });
});
