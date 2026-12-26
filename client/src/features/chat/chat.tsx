import {
  type ComponentProps,
  memo,
  useCallback,
  useEffect,
  useLayoutEffect,
  useMemo,
  useRef,
  useState,
} from "react";
import { ArrowDown } from "lucide-react";
import { Button } from "@/components/ui/button";
import { EmptyState } from "@/components/empty-state";
import { ScrollContainer } from "@/components/scroll-container";
import { cn } from "@/lib/utils";
import { backendErrorMessage } from "@/lib/api-client";
import type { Table } from "@/features/tables";
import { useUser } from "@/features/people";
import { type SocialActions } from "@/features/social";
import { ActionStatus } from "@/components/action-status";
import { type ChatMessage } from "./api";
import { useMarkRead } from "./use-mark-read";
import { useChatActions } from "./actions";
import { canReactTo, nextReaction, nextVote, sentMessages, withSentChat } from "./model";
import { useRealtimeFeed, useRealtimeStatus } from "@/lib/realtime";
import { tableChatFeed } from "@/lib/realtime-connection";
import { useBackendChat } from "./use-chat";
import { MessageRow } from "./messages";
import { Composer } from "./composer";
import { LoadingChat } from "@/components/loading";

/** A table's chat: paged history, text, GIFs and polls, reactions, votes and read position, updated live. */
export function TableChat({
  table,
  onSelectUser,
  social,
  readOnly = false,
  fill = false,
}: {
  table: Pick<Table, "id" | "disabledPermissions" | "pollsEnabled">;
  /** Opens someone's profile from their avatar. */
  onSelectUser?: (userId: string) => void;
  /** Report and Block on other people's messages; omitted in archives. */
  social?: SocialActions | undefined;
  /** A deleted table's archive: history only, no sending, reactions, read position or live updates. */
  readOnly?: boolean;
  /** Fill the parent's height (side panel) instead of capping the history at 60% of the screen. */
  fill?: boolean;
}) {
  const user = useUser();
  const chat = useBackendChat(table.id, { readOnly });
  const { state } = chat;
  useRealtimeFeed(readOnly ? null : tableChatFeed(table.id), () => void chat.refresh());
  // Changes may have been missed while disconnected, so refresh after every reconnect.
  const live = useRealtimeStatus() === "live";
  const { refresh } = chat;
  useEffect(() => {
    if (live) void refresh();
  }, [live, refresh]);
  const [draft, setDraft] = useState("");
  const actions = useChatActions({
    refresh: async (intent) => {
      if (intent.kind === "react" || intent.kind === "vote")
        await chat.refreshAround(intent.messageId);
      else if (intent.kind === "poll") await chat.refresh();
      // Already in the chat (`onSent`), so its copy on the way goes now rather than after the refresh.
      else void chat.refresh();
    },
    onSent: chat.addSent,
    // A text that didn't go comes back to the box to edit, before anything typed since.
    onNotDone: (intent) => {
      if (intent.kind !== "send" || intent.message.kind !== "text") return;
      const { text } = intent.message;
      setDraft((typed) => (typed.trim() ? `${text} ${typed}` : text));
    },
  });
  const { sending } = actions;
  const shown = useMemo(
    () => withSentChat(state.messages, user.id, sending),
    [state.messages, user.id, sending],
  );
  // Only below the newest message; further up in the history they'd be out of place.
  const onTheWay = useMemo(
    () => (state.atEnd ? sentMessages(table.id, user.id, sending) : []),
    [state.atEnd, table.id, user.id, sending],
  );
  const disabled = table.disabledPermissions[user.id] ?? [];
  const { blocked } = actions;
  // Rows are memoized, so they get stable handlers that read the latest props and actions.
  const latest = useRef({ actions, onSelectUser });
  latest.current = { actions, onSelectUser };
  const react = useCallback(
    (message: ChatMessage, emoji: string) =>
      latest.current.actions.start({
        kind: "react",
        tableId: table.id,
        messageId: message.id,
        emoji: nextReaction(message, user.id, emoji),
      }),
    [table.id, user.id],
  );
  const vote = useCallback(
    (message: ChatMessage, option: number) =>
      message.kind === "poll" &&
      latest.current.actions.start({
        kind: "vote",
        tableId: table.id,
        messageId: message.id,
        option: nextVote(message, user.id, option),
      }),
    [table.id, user.id],
  );
  const selectUser = useCallback((userId: string) => latest.current.onSelectUser?.(userId), []);

  useMarkRead(table.id, !readOnly && state.atEnd ? state.messages.at(-1)?.id : undefined);
  const all = useMemo(() => [...shown, ...onTheWay], [shown, onTheWay]);
  const { ref: scroller, pinToBottom } = useChatScroll(all);

  if (state.status === "loading") return <LoadingChat />;
  if (state.status === "error") {
    return (
      <div className="space-y-3 p-4">
        <p role="alert">{backendErrorMessage(state.error)}</p>
        <Button variant="outline" onClick={() => void chat.reload()}>
          Try again
        </Button>
      </div>
    );
  }

  return (
    <section
      className={cn("flex flex-col", fill ? "min-h-0 flex-1" : "rounded-2xl border bg-sidebar/60")}
      aria-label="Table chat"
    >
      <ActionStatus
        actions={actions}
        pendingText={
          actions.pending?.intent.kind === "send"
            ? "A message may not have been sent."
            : actions.pending?.intent.kind === "poll"
              ? "A poll may not have been posted."
              : actions.pending?.intent.kind === "vote"
                ? "A vote may not have been saved."
                : "A reaction may not have been saved."
        }
        checkText="Check the chat first."
      />
      <div className="relative flex min-h-0 flex-1 flex-col">
        <ScrollContainer
          ref={scroller}
          isVisible={false}
          keepPosition={false}
          className={cn(
            "space-y-3 px-4 py-4 [overflow-anchor:none]",
            fill ? "min-h-0 flex-1" : "max-h-[60vh]",
          )}
        >
          {state.olderCursor && (
            <div className="text-center">
              <Button
                variant="ghost"
                size="sm"
                disabled={state.busy}
                onClick={() => void chat.loadOlder()}
              >
                Load older messages
              </Button>
            </div>
          )}
          {all.length === 0 ? (
            <EmptyState>No messages yet. Say hello.</EmptyState>
          ) : (
            <ol role="log" aria-live="polite" className="space-y-3">
              {shown.map((message) => (
                <ChatRow
                  key={message.id}
                  message={message}
                  unreadDivider={message.id === state.firstUnreadId}
                  tableId={table.id}
                  onSelectUser={onSelectUser ? selectUser : undefined}
                  social={readOnly ? undefined : social}
                  canReact={
                    !readOnly && !disabled.includes("react") && !blocked && canReactTo(message)
                  }
                  canVote={!readOnly && !blocked}
                  react={react}
                  vote={vote}
                />
              ))}
              {onTheWay.map((message) => (
                <ChatRow
                  key={message.id}
                  message={message}
                  unreadDivider={false}
                  tableId={table.id}
                  sending
                  canReact={false}
                  canVote={false}
                  react={react}
                  vote={vote}
                />
              ))}
            </ol>
          )}
          {!state.atEnd && (
            <div className="text-center">
              <Button
                variant="ghost"
                size="sm"
                disabled={state.busy}
                onClick={() => void chat.loadNewer()}
              >
                Load newer messages
              </Button>
            </div>
          )}
        </ScrollContainer>
        {(!state.atEnd || state.newBelow) && (
          <Button
            type="button"
            size="sm"
            onClick={() => {
              pinToBottom();
              void chat.jumpToLatest();
            }}
            className="absolute bottom-3 left-1/2 -translate-x-1/2 rounded-full shadow-lg"
          >
            <ArrowDown /> {state.newBelow ? "New messages, jump to latest" : "Jump to latest"}
          </Button>
        )}
      </div>
      {!readOnly && (
        <Composer
          userId={user.id}
          canText={!disabled.includes("text")}
          canGif={!disabled.includes("gifs")}
          canPoll={table.pollsEnabled && !disabled.includes("polls")}
          blocked={blocked}
          text={draft}
          setText={setDraft}
          send={(message) => {
            pinToBottom();
            actions.start({ kind: "send", tableId: table.id, message });
          }}
          startPoll={(poll) => actions.start({ kind: "poll", tableId: table.id, ...poll })}
        />
      )}
    </section>
  );
}

type ChatRowProps = Omit<ComponentProps<typeof MessageRow>, "onReact" | "onVote"> & {
  unreadDivider: boolean;
  react: (message: ChatMessage, emoji: string) => void;
  vote: (message: ChatMessage, option: number) => void;
};

/** One message, re-rendered only when it or its props change: a busy table re-renders often. */
const ChatRow = memo(function ChatRow({ unreadDivider, react, vote, ...props }: ChatRowProps) {
  const { message } = props;
  return (
    <li>
      {unreadDivider && (
        <div className="mb-3 flex items-center gap-2">
          <span className="h-px flex-1 bg-loss" />
          <span className="font-mono text-[10px] font-bold uppercase tracking-widest text-loss">
            New messages
          </span>
          <span className="h-px flex-1 bg-loss" />
        </div>
      )}
      <MessageRow
        {...props}
        onReact={(emoji) => react(message, emoji)}
        onVote={(option) => vote(message, option)}
      />
    </li>
  );
});

/** Keeps the view pinned to the newest message and preserves position when older history loads. */
function useChatScroll(messages: ChatMessage[]) {
  const ref = useRef<HTMLDivElement>(null);
  const previous = useRef({
    first: undefined as string | undefined,
    last: undefined as string | undefined,
    height: 0,
    nearBottom: true,
  });
  useLayoutEffect(() => {
    const element = ref.current;
    if (!element) return;
    const before = previous.current;
    const first = messages[0]?.id;
    const last = messages.at(-1)?.id;
    if (before.first !== undefined && first !== before.first && last === before.last) {
      element.scrollTop += element.scrollHeight - before.height;
    } else if (last !== before.last && before.nearBottom) {
      element.scrollTop = element.scrollHeight;
    }
    previous.current = {
      first,
      last,
      height: element.scrollHeight,
      nearBottom: element.scrollHeight - element.scrollTop - element.clientHeight < 80,
    };
  }, [messages]);
  useEffect(() => {
    const element = ref.current;
    if (!element) return;
    const track = () => {
      previous.current.nearBottom =
        element.scrollHeight - element.scrollTop - element.clientHeight < 80;
    };
    element.addEventListener("scroll", track);
    return () => element.removeEventListener("scroll", track);
  }, []);
  /** The next new message scrolls to the bottom, wherever you were. */
  const pinToBottom = useCallback(() => {
    previous.current.nearBottom = true;
  }, []);
  return { ref, pinToBottom };
}
