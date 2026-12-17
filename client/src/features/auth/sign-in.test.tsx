import { testQueryClient } from "@/test/render";
import { QueryClientProvider } from "@tanstack/react-query";
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import type { ReactNode } from "react";
import { getConfig } from "@/lib/config-api";
import { testConfig } from "@/test/form-rules";
import { getDemo } from "@/features/devdata/api";
import { continueWithGoogle } from "./api";
import { SignIn } from "./sign-in";

vi.mock("@/features/devdata/api", async (importOriginal) => ({
  ...(await importOriginal<typeof import("@/features/devdata/api")>()),
  getDemo: vi.fn(),
}));
vi.mock("@/lib/config-api", () => ({ getConfig: vi.fn() }));
vi.mock("./api", async (importOriginal) => ({
  ...(await importOriginal<typeof import("./api")>()),
  continueWithGoogle: vi.fn(),
}));
vi.mock("@tanstack/react-router", () => ({
  Link: ({ children, to }: { children: ReactNode; to: string }) => <a href={to}>{children}</a>,
}));

const world = { users: 4, follows: 0, blocks: 0, tables: 0, bots: null };

const loginAs = vi.fn();

function renderSignIn() {
  render(
    <QueryClientProvider client={testQueryClient()}>
      <SignIn loginAs={loginAs} notice={null} />
    </QueryClientProvider>,
  );
}

beforeEach(() => {
  vi.resetAllMocks();
  loginAs.mockResolvedValue(undefined);
  vi.mocked(getConfig).mockResolvedValue(testConfig("dev"));
});

describe("sign-in", () => {
  it("leaves for Google when the server has Google sign-in on, with the terms linked", async () => {
    vi.mocked(getConfig).mockResolvedValue(testConfig("dev", true));
    renderSignIn();
    const google = await screen.findByRole("button", { name: "Continue with Google" });
    expect(screen.getByRole("link", { name: "Privacy Policy" })).toHaveAttribute(
      "href",
      "/privacy",
    );
    fireEvent.click(google);
    expect(continueWithGoogle).toHaveBeenCalled();
    expect(loginAs).not.toHaveBeenCalled();
  });

  it("shows production's one Google button in dev, which signs in the demo admin", async () => {
    vi.mocked(getDemo).mockResolvedValue(world);
    renderSignIn();
    const google = await screen.findByRole("button", { name: "Continue with Google" });
    fireEvent.click(google);
    await waitFor(() => expect(loginAs).toHaveBeenCalledWith());
    expect(continueWithGoogle).not.toHaveBeenCalled();
  });

  it("says so when the backend has neither Google nor the demo", async () => {
    vi.mocked(getDemo).mockResolvedValue(null);
    renderSignIn();
    expect(await screen.findByText("Sign-in isn't set up on this server.")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Continue with Google" })).not.toBeInTheDocument();
  });

  it("keeps checking for the mode while the backend is unreachable", async () => {
    vi.mocked(getConfig)
      .mockRejectedValueOnce(new Error("Failed to fetch"))
      .mockResolvedValue(testConfig("dev"));
    vi.mocked(getDemo).mockResolvedValue(world);
    renderSignIn();
    expect(screen.getByLabelText("Checking sign-in options")).toBeInTheDocument();
    expect(
      await screen.findByRole("button", { name: "Continue with Google" }, { timeout: 5000 }),
    ).toBeInTheDocument();
  });
});
