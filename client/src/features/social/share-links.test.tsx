import { QueryClientProvider } from "@tanstack/react-query";
import { act, fireEvent, render, screen, waitFor } from "@testing-library/react";
import type { ReactNode } from "react";
import { Toaster } from "@/components/ui/sonner";
import { SignedInUser } from "@/features/people";
import { getProfile } from "@/features/people/api";
import { BackendError } from "@/lib/api-client";
import { testQueryClient } from "@/test/render";
import { toast } from "sonner";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { acceptShareLink, createShareLink, openShareLink } from "./api";
import { linkTokenIn } from "./opened-link";
import { CopyLinkButton, OpenedLink } from "./share-links";

const navigate = vi.hoisted(() => vi.fn());
vi.mock("@tanstack/react-router", () => ({ useNavigate: () => navigate }));
vi.mock("@/features/people/api", async (importOriginal) => ({
  ...(await importOriginal<typeof import("@/features/people/api")>()),
  getProfile: vi.fn(),
}));
vi.mock("./api", async (importOriginal) => ({
  ...(await importOriginal<typeof import("./api")>()),
  createShareLink: vi.fn(),
  openShareLink: vi.fn(),
  acceptShareLink: vi.fn(),
}));

const me = { id: "00000000-0000-4000-8000-000000000001", username: "me", hue: 1 };
const alex = "00000000-0000-4000-8000-000000000002";
const token = "00000000-0000-4000-8000-0000000000aa";
const table = {
  id: "00000000-0000-4000-8000-000000000003",
  name: "Game Night",
  emoji: "🎲",
  memberPreview: [alex],
  memberCount: 3,
};

const show = (children: ReactNode) =>
  render(
    <QueryClientProvider client={testQueryClient()}>
      <SignedInUser user={me}>{children}</SignedInUser>
      <Toaster />
    </QueryClientProvider>,
  );

beforeEach(() => {
  vi.resetAllMocks();
  vi.mocked(getProfile).mockImplementation(async (id) => ({ id, username: "alex", hue: 2 }));
});
afterEach(() => {
  act(() => void toast.dismiss());
  vi.unstubAllGlobals();
});

describe("copying a link", () => {
  const writeText = vi.fn();
  beforeEach(() => {
    vi.stubGlobal("navigator", { ...window.navigator, clipboard: { writeText } });
    vi.mocked(createShareLink).mockResolvedValue({ token, expiresAt: "2027-01-01T12:00:00Z" });
  });

  it("copies a new link each time, for the table or for a friend", async () => {
    writeText.mockResolvedValue(undefined);
    show(
      <>
        <CopyLinkButton label="Friend" />
        <CopyLinkButton label="Table" tableId={table.id} />
      </>,
    );
    fireEvent.click(screen.getByRole("button", { name: "Friend" }));
    expect(await screen.findByText("Friend link copied")).toBeInTheDocument();
    expect(writeText).toHaveBeenLastCalledWith(`${window.location.origin}/invite/${token}`);
    expect(createShareLink).toHaveBeenLastCalledWith(undefined);
    fireEvent.click(screen.getByRole("button", { name: "Table" }));
    expect(await screen.findByText("Table invite link copied")).toBeInTheDocument();
    expect(createShareLink).toHaveBeenLastCalledWith(table.id);
  });

  it("shows the link when the browser won't copy, and the server's words when there's none", async () => {
    writeText.mockRejectedValue(new Error("denied"));
    show(<CopyLinkButton label="Friend" />);
    fireEvent.click(screen.getByRole("button", { name: "Friend" }));
    expect(await screen.findByText(new RegExp(`/invite/${token}`))).toBeInTheDocument();
    vi.mocked(createShareLink).mockRejectedValue(
      new BackendError("no", 429, "rate_limited", "You're doing that too often."),
    );
    await waitFor(() => expect(screen.getByRole("button", { name: "Friend" })).toBeEnabled());
    fireEvent.click(screen.getByRole("button", { name: "Friend" }));
    expect(await screen.findByText("You're doing that too often.")).toBeInTheDocument();
  });
});

describe("opening a link", () => {
  it("reads the token from its path only", () => {
    expect(linkTokenIn(`/invite/${token}`)).toBe(token);
    expect(linkTokenIn(`/tables/${token}`)).toBeNull();
  });

  it("makes you friends only once you accept", async () => {
    vi.mocked(openShareLink).mockResolvedValue({ fromId: alex, table: null, done: false });
    vi.mocked(acceptShareLink).mockResolvedValue();
    const onDone = vi.fn();
    show(<OpenedLink token={token} onDone={onDone} />);
    expect(await screen.findByText("Be friends with alex?")).toBeInTheDocument();
    expect(acceptShareLink).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole("button", { name: "Be friends" }));
    expect(await screen.findByText("You're friends now.")).toBeInTheDocument();
    expect(acceptShareLink).toHaveBeenCalledExactlyOnceWith(token);
    expect(onDone).toHaveBeenCalled();
    expect(navigate).not.toHaveBeenCalled();
  });

  it("opens the table after joining, and Not now leaves the link unused", async () => {
    vi.mocked(openShareLink).mockResolvedValue({ fromId: alex, table, done: false });
    vi.mocked(acceptShareLink).mockResolvedValue();
    const onDone = vi.fn();
    show(<OpenedLink token={token} onDone={onDone} />);
    expect(await screen.findByText("Join Game Night?")).toBeInTheDocument();
    expect(screen.getByText(/3 people at the table/)).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Not now" }));
    expect(onDone).toHaveBeenCalledOnce();
    expect(acceptShareLink).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole("button", { name: "Join table" }));
    await waitFor(() =>
      expect(navigate).toHaveBeenCalledWith({
        to: "/tables/$tableId",
        params: { tableId: table.id },
      }),
    );
  });

  it("goes straight to a table you're already at", async () => {
    vi.mocked(openShareLink).mockResolvedValue({ fromId: alex, table, done: true });
    const onDone = vi.fn();
    show(<OpenedLink token={token} onDone={onDone} />);
    await waitFor(() => expect(navigate).toHaveBeenCalled());
    expect(onDone).toHaveBeenCalled();
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
  });

  it("says why a link doesn't work and drops it, but keeps it through a server failure", async () => {
    vi.mocked(openShareLink).mockRejectedValue(
      new BackendError("no", 404, "not_found", "This link doesn't work anymore."),
    );
    const onDone = vi.fn();
    const { unmount } = show(<OpenedLink token={token} onDone={onDone} />);
    expect(await screen.findByText("This link doesn't work anymore.")).toBeInTheDocument();
    expect(onDone).toHaveBeenCalled();
    unmount();

    vi.mocked(openShareLink).mockRejectedValue(new BackendError("no", 503));
    const kept = vi.fn();
    show(<OpenedLink token={token} onDone={kept} />);
    expect(await screen.findByText(/Something went wrong on our side/)).toBeInTheDocument();
    expect(kept).not.toHaveBeenCalled();
  });

  it("keeps the dialog open when the table is full", async () => {
    vi.mocked(openShareLink).mockResolvedValue({ fromId: alex, table, done: false });
    vi.mocked(acceptShareLink).mockRejectedValue(
      new BackendError("no", 409, "table_full", "This table is full (500 members)."),
    );
    const onDone = vi.fn();
    show(<OpenedLink token={token} onDone={onDone} />);
    fireEvent.click(await screen.findByRole("button", { name: "Join table" }));
    expect(await screen.findByText("This table is full (500 members).")).toBeInTheDocument();
    expect(onDone).not.toHaveBeenCalled();
  });
});
