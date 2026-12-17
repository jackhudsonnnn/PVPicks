import { testQueryClient } from "@/test/render";
import { signInForTests } from "@/test/signed-in";
import { useState } from "react";
import { QueryClientProvider } from "@tanstack/react-query";
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { deletePlayer, listPlayers } from "./api";
import { getConfig } from "@/lib/config-api";
import { testConfig } from "@/test/form-rules";
import { PlayerList } from "./players";
import { getDemo } from "@/features/devdata/api";
import { signInAs } from "@/features/auth/api";

vi.mock("./api", async (importOriginal) => ({
  ...(await importOriginal<typeof import("./api")>()),
  listPlayers: vi.fn(),
  deletePlayer: vi.fn(),
}));
vi.mock("@/lib/config-api", () => ({ getConfig: vi.fn() }));
vi.mock("@/features/devdata/api", async (importOriginal) => ({
  ...(await importOriginal<typeof import("@/features/devdata/api")>()),
  getDemo: vi.fn(),
}));
vi.mock("@/features/auth/api", async (importOriginal) => ({
  ...(await importOriginal<typeof import("@/features/auth/api")>()),
  signInAs: vi.fn(),
}));

const admin = { id: "123e4567-e89b-42d3-a456-426614174000", username: "admin", hue: 4 };
beforeEach(() => signInForTests(admin));
const player = (username: string, signedIn: boolean, strikes = 0) => ({
  id: `123e4567-e89b-42d3-a456-42661417400${username.length}`,
  username,
  hue: 2,
  status: "ACTIVE" as const,
  lastSignInAt: signedIn ? "2026-11-16T20:00:00Z" : null,
  createdAt: "2026-11-15T20:00:00Z",
  strikes,
  openReports: strikes,
});

/** The page holds the selection (the URL, in the app); this does the same so select and show stay one rule. */
function Harness({ onOpen }: { onOpen: (id: string | null) => void }) {
  const [selected, setSelected] = useState<string | null>(null);
  return (
    <PlayerList
      selected={selected}
      onOpen={(id) => {
        setSelected(id);
        onOpen(id);
      }}
      onClose={() => {
        setSelected(null);
        onOpen(null);
      }}
    />
  );
}

function renderPlayers(onOpen = vi.fn()) {
  render(
    <QueryClientProvider client={testQueryClient()}>
      <Harness onOpen={onOpen} />
    </QueryClientProvider>,
  );
  return onOpen;
}

beforeEach(() => {
  vi.resetAllMocks();
  vi.mocked(getConfig).mockResolvedValue(testConfig("dev"));
  vi.mocked(getDemo).mockResolvedValue(null);
});

describe("admin players", () => {
  it("selects a player to open their audit, and deselects on a second tap", async () => {
    vi.mocked(listPlayers).mockResolvedValue({
      items: [player("dana", true), player("eli", false)],
      nextCursor: null,
    });
    const onOpen = renderPlayers();
    fireEvent.click(await screen.findByRole("button", { name: /^dana/ }));
    expect(onOpen).toHaveBeenLastCalledWith(player("dana", true).id);
    fireEvent.click(screen.getByRole("button", { name: /^dana/ }));
    expect(onOpen).toHaveBeenLastCalledWith(null);
  });

  it("has no Sign in as without the demo", async () => {
    const dana = player("dana", true);
    vi.mocked(listPlayers).mockResolvedValue({ items: [dana], nextCursor: null });
    renderPlayers();
    await screen.findByText("dana");
    expect(screen.queryByRole("button", { name: "Sign in as dana" })).not.toBeInTheDocument();
  });

  it("offers Sign in as with the demo on", async () => {
    const dana = player("dana", true);
    vi.mocked(listPlayers).mockResolvedValue({ items: [dana], nextCursor: null });
    vi.mocked(getDemo).mockResolvedValue({
      users: 4,
      follows: 0,
      blocks: 0,
      tables: 0,
      bots: null,
    });
    // Never settles: the success path reloads the page, which a test can't.
    vi.mocked(signInAs).mockReturnValue(new Promise(() => {}));
    renderPlayers();
    fireEvent.click(await screen.findByRole("button", { name: "Sign in as dana" }));
    await waitFor(() => expect(signInAs).toHaveBeenCalledWith(dana.id));
  });

  it("searches by username, flags strikes and opens a player's audit", async () => {
    vi.mocked(listPlayers).mockImplementation(async (_cursor, _signal, search = "") =>
      search === "da"
        ? { items: [player("dana", true, 2)], nextCursor: null }
        : { items: [player("dana", true, 2), player("eli", false)], nextCursor: null },
    );
    const onOpen = renderPlayers();
    expect(await screen.findByText("eli")).toBeInTheDocument();
    expect(screen.getByText("2/3")).toBeInTheDocument();
    fireEvent.change(screen.getByLabelText("Search players"), { target: { value: "DA" } });
    await waitFor(() => expect(screen.queryByText("eli")).not.toBeInTheDocument());
    expect(listPlayers).toHaveBeenLastCalledWith(null, expect.anything(), "da");
    fireEvent.click(await screen.findByRole("button", { name: /^dana/ }));
    expect(onOpen).toHaveBeenCalledWith(player("dana", true).id);
  });

  it("loads the next page of players from the server", async () => {
    vi.mocked(listPlayers).mockImplementation(async (cursor) =>
      cursor === null
        ? { items: [player("dana", true)], nextCursor: "page-2" }
        : { items: [player("eli", false)], nextCursor: null },
    );
    renderPlayers();
    expect(await screen.findByText("dana")).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Load more" }));
    expect(await screen.findByText("eli")).toBeInTheDocument();
    expect(listPlayers).toHaveBeenLastCalledWith("page-2", expect.anything(), "");
    expect(screen.queryByRole("button", { name: "Load more" })).not.toBeInTheDocument();
  });

  it("deletes a player after a warning about their tables, and says how many bets washed", async () => {
    vi.mocked(listPlayers).mockResolvedValue({ items: [player("dana", true)], nextCursor: null });
    vi.mocked(deletePlayer).mockResolvedValue(2);
    renderPlayers();
    fireEvent.click(await screen.findByRole("button", { name: "Delete account" }));
    expect(
      await screen.findByText(/every open bet they're in washes for everyone/),
    ).toBeInTheDocument();
    expect(deletePlayer).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole("button", { name: "Confirm" }));
    await waitFor(() => expect(deletePlayer).toHaveBeenCalledWith(player("dana", true).id));
    await waitFor(() => expect(listPlayers).toHaveBeenCalledTimes(2));
  });
});
