import { testFormRules } from "@/test/form-rules";
import { describe, expect, it } from "vitest";
import type { ChatMessage } from "./api";
import {
  appendNewer,
  canReactTo,
  mergeRange,
  nextReaction,
  nextVote,
  pollDraft,
  pollResults,
  prependOlder,
  reactionChips,
} from "./model";

const table = "123e4567-e89b-42d3-a456-426614174000";
const me = "123e4567-e89b-42d3-a456-426614174001";
const other = "123e4567-e89b-42d3-a456-426614174002";

function text(n: number, reactions?: ChatMessage["reactions"]): ChatMessage {
  return {
    id: `123e4567-e89b-42d3-a456-4266141741${String(n).padStart(2, "0")}`,
    tableId: table,
    kind: "text",
    authorId: other,
    text: `message ${n}`,
    createdAt: "2026-11-13T12:00:00Z",
    ...(reactions ? { reactions } : {}),
  };
}

const ids = (messages: ChatMessage[]) =>
  messages.map((message) => ("text" in message ? message.text : message.kind));

describe("chat history", () => {
  it("appends newer and prepends older windows without duplicates", () => {
    const loaded = [text(3), text(4)];
    expect(ids(appendNewer(loaded, [text(4), text(5)]))).toEqual([
      "message 3",
      "message 4",
      "message 5",
    ]);
    expect(ids(prependOlder([text(1), text(2), text(3)], loaded))).toEqual([
      "message 1",
      "message 2",
      "message 3",
      "message 4",
    ]);
    expect(appendNewer(loaded, [text(4)])).toBe(loaded);
  });

  it("replaces the range a refreshed window covers", () => {
    const loaded = [text(1), text(2), text(3), text(4), text(5)];
    const updated = text(3, [{ userId: me, emoji: "🔥" }]);
    const merged = mergeRange(loaded, [text(2), updated, text(4)]);
    expect(ids(merged)).toEqual(["message 1", "message 2", "message 3", "message 4", "message 5"]);
    expect(merged[2]?.reactions).toEqual([{ userId: me, emoji: "🔥" }]);
  });

  it("updates reactions next to a standings card (bigint amounts)", () => {
    const settled: ChatMessage = {
      id: "123e4567-e89b-42d3-a456-426614174199",
      tableId: table,
      kind: "settlement",
      createdAt: "2026-11-13T12:00:00Z",
      sessionId: "123e4567-e89b-42d3-a456-426614174198",
      sessionSummary: {
        hostId: me,
        standings: [
          { userId: other, netCents: 125n, topUpsCents: 0n },
          { userId: me, netCents: -125n, topUpsCents: 0n },
        ],
      },
    };
    const loaded = [text(1), settled];
    const merged = mergeRange(loaded, [text(1, [{ userId: me, emoji: "😂" }]), { ...settled }]);
    expect(merged[0]?.reactions).toEqual([{ userId: me, emoji: "😂" }]);
    expect(merged[1]).toBe(settled);
  });

  it("drops messages that disappeared from the covered range and extends at the live end", () => {
    const loaded = [text(1), text(2), text(3)];
    expect(ids(mergeRange(loaded, [text(2), text(4)]))).toEqual([
      "message 1",
      "message 2",
      "message 4",
    ]);
  });

  it("keeps unchanged messages, and the whole list when nothing changed", () => {
    const loaded = [text(1), text(2), text(3)];
    expect(mergeRange(loaded, [text(2), text(3)])).toBe(loaded);
    const merged = mergeRange(loaded, [text(2), text(3, [{ userId: me, emoji: "🔥" }])]);
    expect(merged[1]).toBe(loaded[1]);
    expect(merged[2]).not.toBe(loaded[2]);
  });

  it("ignores a window that does not overlap, rather than leaving a gap", () => {
    const loaded = [text(1), text(2)];
    expect(mergeRange(loaded, [text(8), text(9)])).toBe(loaded);
  });
});

describe("reactions", () => {
  it("summarizes chips and toggles one reaction per person", () => {
    const message = text(1, [
      { userId: me, emoji: "🔥" },
      { userId: other, emoji: "🔥" },
    ]);
    expect(reactionChips(message, me)).toEqual([
      { emoji: "🔥", count: 2, mine: true, userIds: [me, other] },
    ]);
    expect(nextReaction(message, me, "🔥")).toBeNull();
    expect(nextReaction(message, me, "😂")).toBe("😂");
    expect(canReactTo(message)).toBe(true);
    expect(canReactTo({ ...message, kind: "system", text: "Table created" } as ChatMessage)).toBe(
      false,
    );
  });
});

describe("polls", () => {
  const me = "123e4567-e89b-42d3-a456-426614174000";
  const other = "123e4567-e89b-42d3-a456-426614174001";
  const poll = {
    id: "123e4567-e89b-42d3-a456-426614174009",
    tableId: "123e4567-e89b-42d3-a456-426614174002",
    createdAt: "2026-11-13T12:00:00Z",
    kind: "poll" as const,
    authorId: other,
    text: "Q?",
    poll: {
      options: ["A", "B", "C"],
      votes: [
        { userId: other, option: 2 },
        { userId: me, option: 0 },
      ],
    },
  };

  it("groups voters by option and finds your vote", () => {
    const results = pollResults(poll, me);
    expect(results.options.map((o) => o.voters)).toEqual([[me], [], [other]]);
    expect(results.options.map((o) => o.count)).toEqual([1, 0, 1]);
    expect(results.total).toBe(2);
    expect(results.mine).toBe(0);
    expect(pollResults(poll, "someone-else").mine).toBeNull();
  });

  it("counts a vote from someone you blocked without naming them", () => {
    const hidden = {
      ...poll,
      poll: { ...poll.poll, votes: [...poll.poll.votes, { userId: null, option: 2 }] },
    };
    const results = pollResults(hidden, me);
    expect(results.options.map((o) => o.voters)).toEqual([[me], [], [other]]);
    expect(results.options.map((o) => o.count)).toEqual([1, 0, 2]);
    expect(results.total).toBe(3);
  });

  it("toggles your vote off when you pick it again", () => {
    expect(nextVote(poll, me, 0)).toBeNull();
    expect(nextVote(poll, me, 1)).toBe(1);
  });

  it("validates and trims a draft", () => {
    expect(pollDraft(testFormRules, "  ", ["a", "b"])).toEqual({
      problem: "Ask a question first.",
    });
    expect(pollDraft(testFormRules, "Q", ["a", " "])).toEqual({
      problem: "Add at least two options.",
    });
    expect(pollDraft(testFormRules, "Q", ["Yes", "yes"])).toEqual({
      problem: "Each option has to be different.",
    });
    expect(pollDraft(testFormRules, "Q", ["x".repeat(81), "b"])).toHaveProperty("problem");
    expect(pollDraft(testFormRules, " Q ", [" a ", "", "b"])).toEqual({
      question: "Q",
      options: ["a", "b"],
    });
  });
});
