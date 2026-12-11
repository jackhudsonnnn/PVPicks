import { testQueryClient } from "@/test/render";
import { signInForTests } from "@/test/signed-in";
import { QueryClientProvider } from "@tanstack/react-query";
import { fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { changeUser, listFlagged, listReports, moderate, type ModerationReport } from "./api";
import { Moderation } from "./moderation";

vi.mock("./api", async (importOriginal) => ({
  ...(await importOriginal<typeof import("./api")>()),
  listReports: vi.fn(),
  listFlagged: vi.fn(),
  moderate: vi.fn(),
  changeUser: vi.fn(),
}));

const admin = { id: "123e4567-e89b-42d3-a456-426614174000", username: "boss", hue: 1 };
beforeEach(() => signInForTests(admin));
const target = {
  id: "123e4567-e89b-42d3-a456-426614174002",
  username: "troll",
  hue: 1,
  status: "ACTIVE" as const,
  strikes: 2,
};
const report: ModerationReport = {
  id: "123e4567-e89b-42d3-a456-426614174010",
  reason: "harassment",
  note: "keeps at it",
  status: "OPEN",
  createdAt: "2026-11-14T12:00:00Z",
  reporter: {
    id: "123e4567-e89b-42d3-a456-426614174001",
    username: "victim",
    hue: 1,
    status: "ACTIVE",
    strikes: 0,
  },
  target,
  tableId: "123e4567-e89b-42d3-a456-426614174020",
  tableName: "Game Night",
  messageSnapshot: "you're terrible",
};

function renderQueue() {
  render(
    <QueryClientProvider client={testQueryClient()}>
      <Moderation />
    </QueryClientProvider>,
  );
}

beforeEach(() => {
  vi.resetAllMocks();
  vi.mocked(listReports).mockResolvedValue({ items: [report], nextCursor: null });
  vi.mocked(listFlagged).mockResolvedValue({
    items: [{ ...target, status: "FROZEN", strikes: 3 }],
    nextCursor: null,
  });
});

describe("moderation", () => {
  it("shows a report with the reported message and warns before a freezing strike", async () => {
    vi.mocked(moderate).mockResolvedValue({ strikes: 3, frozen: true });
    renderQueue();
    expect(await screen.findByText("“you're terrible”")).toBeInTheDocument();
    expect(screen.getByText("at Game Night")).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Give a strike" }));
    const dialog = within(await screen.findByRole("alertdialog"));
    expect(dialog.getByText(/third strike/)).toBeInTheDocument();
    fireEvent.click(dialog.getByRole("button", { name: "Confirm" }));
    await waitFor(() => expect(moderate).toHaveBeenCalledWith("strike", report.id));
  });

  it("dismisses a report, and unfreezes a frozen player", async () => {
    vi.mocked(moderate).mockResolvedValue(null);
    vi.mocked(changeUser).mockResolvedValue();
    renderQueue();
    fireEvent.click(await screen.findByRole("button", { name: "Dismiss" }));
    await waitFor(() => expect(moderate).toHaveBeenCalledWith("dismiss", report.id));
    fireEvent.click(await screen.findByRole("button", { name: "Unfreeze" }));
    await waitFor(() => expect(changeUser).toHaveBeenCalledWith("unfreeze", target.id));
  });

  it("searches strikes and frozen accounts by username", async () => {
    renderQueue();
    expect(await screen.findByRole("button", { name: "Unfreeze" })).toBeInTheDocument();
    vi.mocked(listFlagged).mockResolvedValue({ items: [], nextCursor: null });
    fireEvent.change(screen.getByLabelText("Search strikes and frozen accounts"), {
      target: { value: "ZZ" },
    });
    expect(await screen.findByText("No flagged usernames start with that.")).toBeInTheDocument();
    expect(listFlagged).toHaveBeenLastCalledWith(null, expect.anything(), "zz");
  });
});
