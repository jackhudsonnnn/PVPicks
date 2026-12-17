import { testQueryClient } from "@/test/render";
import { QueryClientProvider } from "@tanstack/react-query";
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import type { ReactNode } from "react";
import { getConfig } from "@/lib/config-api";
import { testConfig } from "@/test/form-rules";
import { getDemo } from "@/features/devdata/api";
import { AdminSignIn } from "./admin-sign-in";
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

const login = vi.fn();
const loginAs = vi.fn();
const loginWithCode = vi.fn();

function renderSignIn(
  page: ReactNode = <SignIn loginAs={loginAs} loginWithCode={loginWithCode} notice={null} />,
) {
  render(<QueryClientProvider client={testQueryClient()}>{page}</QueryClientProvider>);
}

beforeEach(() => {
  vi.resetAllMocks();
  login.mockResolvedValue(undefined);
  loginAs.mockResolvedValue(undefined);
  loginWithCode.mockResolvedValue(undefined);
  vi.mocked(getConfig).mockResolvedValue(testConfig("dev"));
});

describe("sign-in", () => {
  it("leaves for Google when the server has Google sign-in on, with the terms linked", async () => {
    vi.mocked(getConfig).mockResolvedValue(testConfig("dev", true));
    renderSignIn();
    const google = await screen.findByRole("button", { name: "Continue with Google" });
    expect(screen.queryByLabelText("Your code")).not.toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Privacy Policy" })).toHaveAttribute(
      "href",
      "/privacy",
    );
    fireEvent.click(google);
    expect(continueWithGoogle).toHaveBeenCalled();
    expect(loginAs).not.toHaveBeenCalled();
  });

  it("gives production admins Google only, without a password form", async () => {
    vi.mocked(getConfig).mockResolvedValue(testConfig("prod", true));
    renderSignIn(<AdminSignIn login={login} notice={null} />);
    fireEvent.click(await screen.findByRole("button", { name: "Continue with Google" }));
    expect(continueWithGoogle).toHaveBeenCalled();
    expect(screen.queryByLabelText("Password")).not.toBeInTheDocument();
  });

  it("shows production's one Google button in dev, which signs in the demo admin", async () => {
    vi.mocked(getDemo).mockResolvedValue(world);
    renderSignIn();
    const google = await screen.findByRole("button", { name: "Continue with Google" });
    expect(screen.queryByLabelText("Your code")).not.toBeInTheDocument();
    fireEvent.click(google);
    await waitFor(() => expect(loginAs).toHaveBeenCalledWith());
  });

  it("asks for a code on a dev backend without the demo", async () => {
    vi.mocked(getDemo).mockResolvedValue(null);
    renderSignIn();
    expect(await screen.findByLabelText("Your code")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Continue with Google" })).not.toBeInTheDocument();
  });

  it("asks LAN players for their username and code, with no way to the admin form", async () => {
    vi.mocked(getConfig).mockResolvedValue(testConfig("lan"));
    renderSignIn();
    const code = await screen.findByLabelText("Your code");
    expect(screen.queryByLabelText("Password")).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Admin" })).not.toBeInTheDocument();
    fireEvent.change(code, { target: { value: "k7-qm" } });
    // Both are needed: the code alone doesn't say whose it is.
    expect(screen.getByRole("button", { name: "Sign in" })).toBeDisabled();
    fireEvent.change(screen.getByLabelText("Username"), { target: { value: "dana" } });
    fireEvent.click(screen.getByRole("button", { name: "Sign in" }));
    await waitFor(() => expect(loginWithCode).toHaveBeenCalledWith("dana", "K7-QM"));
  });

  it("signs the admin in with a password at /admin", async () => {
    renderSignIn(<AdminSignIn login={login} notice={null} />);
    fireEvent.change(screen.getByLabelText("Username"), { target: { value: "boss" } });
    fireEvent.change(screen.getByLabelText("Password"), { target: { value: "a long password" } });
    fireEvent.click(screen.getByRole("button", { name: "Sign in" }));
    await waitFor(() => expect(login).toHaveBeenCalledWith("boss", "a long password"));
    expect(screen.getByRole("link", { name: "I have a player code" })).toHaveAttribute("href", "/");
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
