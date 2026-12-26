import { testQueryClient } from "@/test/render";
import { signInForTests } from "@/test/signed-in";
import { QueryClientProvider } from "@tanstack/react-query";
import { fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { BackendError } from "@/lib/api-client";
import { approveSignupRequest, declineSignupRequest, listSignupRequests } from "./api";
import { SignupRequests } from "./signup-requests";

vi.mock("./api", async (importOriginal) => ({
  ...(await importOriginal<typeof import("./api")>()),
  listSignupRequests: vi.fn(),
  approveSignupRequest: vi.fn(),
  declineSignupRequest: vi.fn(),
}));

const admin = { id: "123e4567-e89b-42d3-a456-426614174000", username: "admin", hue: 4 };
const joann = {
  id: "123e4567-e89b-42d3-a456-426614174001",
  username: "joann",
  email: "joann@gmail.com",
  createdAt: "2026-12-20T20:00:00Z",
  expiresAt: "2027-01-19T20:00:00Z",
};
const nomail = {
  id: "123e4567-e89b-42d3-a456-426614174002",
  username: "quiet_one",
  email: null,
  createdAt: "2026-12-23T20:00:00Z",
  expiresAt: "2027-01-22T20:00:00Z",
};

beforeEach(() => {
  signInForTests(admin);
  vi.mocked(listSignupRequests).mockResolvedValue({ items: [joann, nomail], nextCursor: null });
  vi.mocked(approveSignupRequest).mockResolvedValue({ username: "joann" });
  vi.mocked(declineSignupRequest).mockResolvedValue();
});

function renderRequests() {
  render(
    <QueryClientProvider client={testQueryClient()}>
      <SignupRequests />
    </QueryClientProvider>,
  );
}

describe("sign-up requests", () => {
  it("lists who is waiting and lets one in or declines one", async () => {
    renderRequests();
    const card = await screen.findByRole("article", { name: "joann" });
    expect(within(card).getByText("joann@gmail.com")).toBeInTheDocument();
    expect(
      within(screen.getByRole("article", { name: "quiet_one" })).getByText("No verified email"),
    ).toBeInTheDocument();

    fireEvent.click(within(card).getByRole("button", { name: "Let joann in" }));
    await waitFor(() => expect(approveSignupRequest).toHaveBeenCalledWith(joann.id));
    fireEvent.click(screen.getByRole("button", { name: "Decline quiet_one" }));
    await waitFor(() => expect(declineSignupRequest).toHaveBeenCalledWith(nomail.id));
  });

  it("takes an answered request off the list at once and puts it back if that's refused", async () => {
    vi.mocked(approveSignupRequest).mockRejectedValue(
      new BackendError("x", 409, "username_taken", "Someone took that username."),
    );
    renderRequests();
    fireEvent.click(await screen.findByRole("button", { name: "Let joann in" }));
    expect(screen.queryByRole("article", { name: "joann" })).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Decline quiet_one" })).toBeEnabled();
    expect(await screen.findByRole("article", { name: "joann" })).toBeInTheDocument();
  });

  it("says when no one is waiting", async () => {
    vi.mocked(listSignupRequests).mockResolvedValue({ items: [], nextCursor: null });
    renderRequests();
    expect(await screen.findByText("No one is waiting to join.")).toBeInTheDocument();
  });
});
