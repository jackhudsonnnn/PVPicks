import { QUICK_REACTIONS, summarize, type ReactionSummary } from "./reactions";
import type { ChatIntent } from "./actions";
import type { ChatMessage } from "./api";
import type { FormRules } from "@/lib/config-api";
import { filledOptions, optionsProblem, textProblem } from "@/lib/form-rules";

/**
 * Pure helpers for the loaded chat history. The server orders messages by an internal sequence that clients
 * cannot see, so windows are combined by position: older windows go before, newer windows after, and a
 * refreshed window replaces the range it overlaps.
 */

export { QUICK_REACTIONS };

/** Appends a newer window, skipping messages already loaded. */
export function appendNewer(loaded: ChatMessage[], items: ChatMessage[]): ChatMessage[] {
  const ids = new Set(loaded.map((message) => message.id));
  const fresh = items.filter((message) => !ids.has(message.id));
  return fresh.length ? [...loaded, ...fresh] : loaded;
}

/** Prepends an older window, skipping messages already loaded. */
export function prependOlder(items: ChatMessage[], loaded: ChatMessage[]): ChatMessage[] {
  const ids = new Set(loaded.map((message) => message.id));
  const fresh = items.filter((message) => !ids.has(message.id));
  return fresh.length ? [...fresh, ...loaded] : loaded;
}

// Standings amounts are bigints, which JSON.stringify rejects on its own.
const bigintSafe = (_key: string, value: unknown) =>
  typeof value === "bigint" ? `${value}n` : value;

function sameMessage(a: ChatMessage, b: ChatMessage) {
  return JSON.stringify(a, bigintSafe) === JSON.stringify(b, bigintSafe);
}

/**
 * Replaces the loaded range that a refreshed window covers, so reactions update and messages hidden since
 * (for example after a block) disappear. A window that does not overlap the loaded range is ignored: placing
 * it would leave a gap.
 */
export function mergeRange(loaded: ChatMessage[], items: ChatMessage[]): ChatMessage[] {
  if (items.length === 0) return loaded;
  const position = new Map(loaded.map((message, index) => [message.id, index]));
  const overlapping = items
    .map((message) => position.get(message.id))
    .filter((i) => i !== undefined);
  if (overlapping.length === 0) return loaded;
  const start = Math.min(...overlapping);
  const end = Math.max(...overlapping);
  const firstInWindow = position.get(items[0]!.id);
  const lastInWindow = position.get(items.at(-1)!.id);
  // Messages inside the covered range that the window no longer contains are gone.
  const before = loaded.slice(0, firstInWindow ?? start);
  const after = lastInWindow === undefined ? [] : loaded.slice(Math.max(end, lastInWindow) + 1);
  const windowIds = new Set(items.map((message) => message.id));
  // Unchanged messages keep their objects, so their rows don't re-render.
  const kept = new Map(loaded.map((message) => [message.id, message]));
  const merged = [
    ...before.filter((m) => !windowIds.has(m.id)),
    ...items.map((m) => {
      const old = kept.get(m.id);
      return old && sameMessage(old, m) ? old : m;
    }),
    ...after.filter((m) => !windowIds.has(m.id)),
  ];
  return merged.length === loaded.length && merged.every((m, i) => m === loaded[i])
    ? loaded
    : merged;
}

export function canReactTo(message: ChatMessage) {
  return message.kind === "text" || message.kind === "gif" || message.kind === "poll";
}

/** Reaction chips for a message, most popular first. */
export function reactionChips(message: ChatMessage, me: string): ReactionSummary[] {
  const byEmoji: Record<string, string[]> = {};
  for (const reaction of message.reactions ?? []) {
    (byEmoji[reaction.emoji] ??= []).push(reaction.userId);
  }
  return summarize(byEmoji, me);
}

/** One reaction per person: choosing your current emoji removes it, anything else replaces it. */
export function nextReaction(message: ChatMessage, me: string, emoji: string): string | null {
  const mine = message.reactions?.find((reaction) => reaction.userId === me)?.emoji;
  return mine === emoji ? null : emoji;
}

type Poll = Extract<ChatMessage, { kind: "poll" }>;

/**
 * Each option with its vote count and named voters (oldest vote first), plus the viewer's own choice. A vote from
 * someone you blocked counts but comes without a name.
 */
export function pollResults(message: Poll, me: string) {
  const options = message.poll.options.map((label) => ({
    label,
    count: 0,
    voters: [] as string[],
  }));
  for (const vote of message.poll.votes) {
    const option = options[vote.option];
    if (!option) continue;
    option.count += 1;
    if (vote.userId) option.voters.push(vote.userId);
  }
  const mine = message.poll.votes.find((vote) => vote.userId === me)?.option ?? null;
  return { options, total: message.poll.votes.length, mine };
}

/** Choosing your current option removes your vote; anything else sets or changes it. */
export function nextVote(message: Poll, me: string, option: number): number | null {
  return pollResults(message, me).mine === option ? null : option;
}

/** The trimmed poll to send, or the server's sentence for why it can't be sent. Blank option rows are ignored. */
export function pollDraft(
  rules: FormRules | undefined,
  question: string,
  options: string[],
): { question: string; options: string[] } | { problem: string } {
  const problem =
    textProblem(rules?.pollQuestion, question) ?? optionsProblem(rules?.pollOptions, options);
  return problem ? { problem } : { question: question.trim(), options: filledOptions(options) };
}

/**
 * The chat with your reactions and votes on their way to the server, which show at once; the server's answer replaces
 * them. Untouched messages keep their objects, so their rows don't re-render.
 */
export function withSentChat(
  messages: ChatMessage[],
  me: string,
  sending: readonly ChatIntent[],
): ChatMessage[] {
  return sending.reduce((shown, intent) => {
    if (intent.kind !== "react" && intent.kind !== "vote") return shown;
    return shown.map((message) => {
      if (message.id !== intent.messageId) return message;
      if (intent.kind === "react") {
        const others = (message.reactions ?? []).filter((reaction) => reaction.userId !== me);
        return {
          ...message,
          reactions: intent.emoji ? [...others, { userId: me, emoji: intent.emoji }] : others,
        };
      }
      if (message.kind !== "poll") return message;
      const others = message.poll.votes.filter((vote) => vote.userId !== me);
      return {
        ...message,
        poll: {
          ...message.poll,
          votes:
            intent.option === null ? others : [...others, { userId: me, option: intent.option }],
        },
      };
    });
  }, messages);
}

/** Your texts and GIFs on their way, as messages for the end of the chat. */
export function sentMessages(
  tableId: string,
  me: string,
  sending: readonly ChatIntent[],
): ChatMessage[] {
  return sending.flatMap((intent, index) =>
    intent.kind === "send" && intent.tableId === tableId
      ? [
          {
            ...intent.message,
            id: `sending-${index}`,
            tableId,
            authorId: me,
            createdAt: new Date().toISOString(),
          },
        ]
      : [],
  );
}
