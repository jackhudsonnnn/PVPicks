import { testQueryClient } from "@/test/render";
import { signInForTests } from "@/test/signed-in";
import { QueryClientProvider } from "@tanstack/react-query";
import { fireEvent, within, render, screen, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { BackendError } from "@/lib/api-client";
import { PreferencesPage } from "./preferences";
import {
  getInvitePreferences,
  putInvitePreferences,
  updateProfile,
  deleteAccount,
  signOutOtherDevices,
} from "./api";

vi.mock("./api", async (importOriginal) => ({
  ...(await importOriginal<typeof import("./api")>()),
  getInvitePreferences: vi.fn(),
  putInvitePreferences: vi.fn(),
  updateProfile: vi.fn(),
  deleteAccount: vi.fn(),
  signOutOtherDevices: vi.fn(),
}));
const onAccountDeleted = vi.fn();

const me = { id: "123e4567-e89b-42d3-a456-426614174000", username: "me_one", hue: 2 };
beforeEach(() => signInForTests(me));

function renderPage() {
  return render(
    <QueryClientProvider client={testQueryClient()}>
      <PreferencesPage onAccountDeleted={onAccountDeleted} />
    </QueryClientProvider>,
  );
}

beforeEach(() => {
  localStorage.clear();
  vi.clearAllMocks();
  vi.mocked(getInvitePreferences).mockResolvedValue({
    friends: "open",
    following: "request",
    followers: "closed",
  });
  vi.mocked(putInvitePreferences).mockResolvedValue();
  vi.mocked(updateProfile).mockResolvedValue({ ...me, username: "new_name" });
});

describe("preferences page", () => {
  it("changes who can add you, keeping the other setting", async () => {
    renderPage();
    // The first "Closed" belongs to the Friends row.
    fireEvent.click((await screen.findAllByRole("tab", { name: "Closed" }))[0]!);
    await waitFor(() =>
      expect(putInvitePreferences).toHaveBeenCalledWith(
        { friends: "closed", following: "request", followers: "closed" },
        expect.any(String),
      ),
    );
    expect(
      await screen.findByText(/Pending invitations that no longer qualify/),
    ).toBeInTheDocument();
  });

  it("opens Hosts who follow you, which starts closed", async () => {
    renderPage();
    const row = await screen.findByRole("tablist", {
      name: "Hosts who follow you: who can add you",
    });
    expect(within(row).getByRole("tab", { name: "Closed" })).toHaveAttribute(
      "aria-selected",
      "true",
    );
    fireEvent.click(within(row).getByRole("tab", { name: "Request" }));
    await waitFor(() =>
      expect(putInvitePreferences).toHaveBeenCalledWith(
        { friends: "open", following: "request", followers: "request" },
        expect.any(String),
      ),
    );
  });

  it("validates and saves a new username and color", async () => {
    renderPage();
    fireEvent.click(screen.getByRole("tab", { name: "Account" }));
    const field = await screen.findByLabelText("Username");
    fireEvent.change(field, { target: { value: "no spaces!" } });
    fireEvent.click(screen.getByRole("button", { name: "Save username" }));
    expect(screen.getByRole("alert")).toHaveTextContent("letters, numbers and underscores");
    expect(updateProfile).not.toHaveBeenCalled();
    fireEvent.change(field, { target: { value: " New_Name " } });
    fireEvent.click(screen.getByRole("button", { name: "Save username" }));
    await waitFor(() =>
      expect(updateProfile).toHaveBeenCalledWith({ username: "new_name" }, expect.any(String)),
    );
    fireEvent.click(await screen.findByRole("radio", { name: "Color 4" }));
    await waitFor(() =>
      expect(updateProfile).toHaveBeenLastCalledWith({ hue: 4 }, expect.any(String)),
    );
  });

  it("reports a taken username", async () => {
    vi.mocked(updateProfile).mockRejectedValue(
      new BackendError("x", 409, "username_taken", "Someone already has that username."),
    );
    renderPage();
    fireEvent.click(screen.getByRole("tab", { name: "Account" }));
    fireEvent.change(await screen.findByLabelText("Username"), { target: { value: "pro" } });
    fireEvent.click(screen.getByRole("button", { name: "Save username" }));
    expect(await screen.findByText("Someone already has that username.")).toBeInTheDocument();
  });

  it("signs out of other devices, keeping this one, and says how many", async () => {
    vi.mocked(signOutOtherDevices)
      .mockResolvedValueOnce(2)
      .mockResolvedValueOnce(0)
      .mockRejectedValueOnce(
        new BackendError(
          "Something went wrong.",
          500,
          "server_error",
          "Something went wrong. Try again in a moment.",
        ),
      );
    renderPage();
    fireEvent.click(screen.getByRole("tab", { name: "Account" }));
    const button = await screen.findByRole("button", { name: "Sign out of other devices" });
    fireEvent.click(button);
    expect(await screen.findByText("Signed out of 2 other sessions.")).toBeInTheDocument();
    fireEvent.click(button);
    expect(await screen.findByText("You weren't signed in anywhere else.")).toBeInTheDocument();
    fireEvent.click(button);
    expect(await screen.findByRole("alert")).toHaveTextContent("Something went wrong.");
    expect(onAccountDeleted).not.toHaveBeenCalled();
  });

  it("deletes the account once you're square, after typing your username", async () => {
    vi.mocked(deleteAccount)
      .mockRejectedValueOnce(
        new BackendError(
          "x",
          409,
          "account_not_square",
          "Finish your bets first: you're in an Active or Pending bet.",
        ),
      )
      .mockResolvedValueOnce();
    renderPage();
    fireEvent.click(screen.getByRole("tab", { name: "Account" }));
    fireEvent.click(await screen.findByRole("button", { name: "Delete my account" }));
    const confirm = await screen.findByLabelText(/to confirm/);
    const remove = screen.getByRole("button", { name: "Delete forever" });
    fireEvent.change(confirm, { target: { value: "someone else" } });
    expect(remove).toBeDisabled();
    fireEvent.change(confirm, { target: { value: me.username } });
    fireEvent.click(remove);
    expect(await screen.findByRole("alert")).toHaveTextContent("in an Active or Pending bet");
    expect(onAccountDeleted).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole("button", { name: "Delete forever" }));
    await waitFor(() => expect(onAccountDeleted).toHaveBeenCalledOnce());
    expect(deleteAccount).toHaveBeenLastCalledWith(me.username);
  });
});
