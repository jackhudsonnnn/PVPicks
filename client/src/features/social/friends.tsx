import { useState } from "react";
import { keepPreviousData, useInfiniteQuery } from "@tanstack/react-query";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { EmptyState } from "@/components/empty-state";
import { SegmentedTabs } from "@/components/segmented-tabs";
import { backendErrorMessage } from "@/lib/api-client";
import { PersonAvatar, PersonName, usePerson, useUser } from "@/features/people";
import { ActionStatus } from "@/components/action-status";
import { ConfirmAction } from "@/components/confirm-action";
import { userKey } from "@/lib/query-keys";
import { useDebounced } from "@/lib/use-debounced";
import { searchUsers, type Relationships } from "./api";
import { useSocialActions } from "./actions";
import { useRelationships } from "./queries";
import { BlockDialog } from "./safety";
import { peopleIn, searchTerm } from "./rules";
import { LoadingList } from "@/components/loading";
import { AnimatedItem, AnimatedList } from "@/components/animated-list";
import { PageEdge } from "@/components/client-pages";
import { ScrollContainer } from "@/components/scroll-container";
import { useClientPages } from "@/components/use-client-pages";

const noRelationships: Relationships = {
  followingIds: [],
  followerIds: [],
  friendIds: [],
  blockedIds: [],
};

type Tab = "find" | "followers" | "following" | "blocked";

/** Each list's name, for screen readers. */
const LIST_LABELS: Record<Exclude<Tab, "find">, string> = {
  followers: "Followers",
  following: "Following",
  blocked: "Blocked",
};

/**
 * Friends: your people in tabs (find, followers, following, blocked), each newest first. Friends are people in both
 * Followers and Following, so they have no tab of their own.
 */
export function FriendsPage() {
  const user = useUser();
  const relationships = useRelationships(user.id);
  const actions = useSocialActions();
  const [tab, setTab] = useState<Tab>("find");
  const data = relationships.data ?? noRelationships;

  const row = (id: string) => <PersonRow key={id} id={id} relationships={data} actions={actions} />;

  return (
    <div className="space-y-10">
      <h1 className="sr-only">Friends</h1>
      <section className="space-y-4" aria-labelledby="network-heading">
        <h2
          id="network-heading"
          className="font-mono text-xs font-bold uppercase tracking-[0.2em] text-muted-foreground"
        >
          My network
        </h2>
        <ActionStatus
          actions={actions}
          pendingText="A follow, block or invitation change may not have been saved."
          checkText="Check your people lists first."
        />
        {relationships.isPending ? (
          <LoadingList label="Loading people" rows={4} rowClassName="h-14" />
        ) : relationships.isError ? (
          <div className="space-y-3">
            <p role="alert">{backendErrorMessage(relationships.error)}</p>
            <Button variant="outline" onClick={() => void relationships.refetch()}>
              Try again
            </Button>
          </div>
        ) : (
          <>
            <SegmentedTabs
              size="sm"
              ariaLabel="People"
              tabs={[
                { id: "find", label: "Find" },
                { id: "followers", label: "Followers" },
                { id: "following", label: "Following" },
                { id: "blocked", label: "Blocked" },
              ]}
              value={tab}
              onChange={setTab}
            />
            {tab === "find" ? (
              <FindPeople row={row} />
            ) : peopleIn(tab, data).length === 0 ? (
              <EmptyState boxed>No one here yet.</EmptyState>
            ) : (
              <PeopleRow key={tab} ids={peopleIn(tab, data)} row={row} label={LIST_LABELS[tab]} />
            )}
          </>
        )}
      </section>
    </div>
  );
}

/** Search waits for at least this many characters and for typing to pause this long. */
const SEARCH_MIN = 3;
const SEARCH_DELAY_MS = 500;

function FindPeople({ row }: { row: (id: string) => React.ReactNode }) {
  const user = useUser();
  const [text, setText] = useState("");
  const valid = searchTerm(text);
  const tooShort = valid !== null && valid.length < SEARCH_MIN;
  const settled = useDebounced(tooShort ? null : valid, SEARCH_DELAY_MS);
  // Searches once typing pauses; the last results stay up meanwhile so the list doesn't flicker.
  const term = valid === null || tooShort ? null : settled;
  const results = useInfiniteQuery({
    queryKey: userKey(user.id, "search", term ?? ""),
    queryFn: ({ pageParam, signal }) => searchUsers(term!, pageParam, signal),
    initialPageParam: null as string | null,
    getNextPageParam: (page) => page.nextCursor,
    enabled: term !== null,
    placeholderData: keepPreviousData,
  });
  const people = results.data?.pages.flatMap((page) => page.items) ?? [];
  return (
    <div className="space-y-3">
      <Input
        aria-label="Search usernames"
        placeholder="Search usernames"
        value={text}
        onChange={(event) => setText(event.target.value)}
      />
      {text.trim() && valid === null ? (
        <p className="text-sm text-muted-foreground">
          Usernames use up to 15 letters, numbers and underscores.
        </p>
      ) : tooShort ? (
        <p className="text-sm text-muted-foreground">
          Type at least {SEARCH_MIN} characters to search.
        </p>
      ) : valid === null ? null : term === null || results.isPending ? (
        <LoadingList label="Searching" rows={2} rowClassName="h-14" />
      ) : results.isError ? (
        <p role="alert">{backendErrorMessage(results.error)}</p>
      ) : people.length === 0 ? (
        <EmptyState boxed>No one found.</EmptyState>
      ) : (
        <PeopleRow
          key={term}
          ids={people.map((person) => person.id)}
          row={row}
          label="Search results"
          more={
            results.hasNextPage && !results.isFetchingNextPage
              ? () => void results.fetchNextPage()
              : undefined
          }
        />
      )}
    </div>
  );
}

/**
 * People as a sideways row of cards. Long lists mount 20 cards at a time and add more as you scroll toward the end; `more` loads the next server page instead (search).
 */
function PeopleRow({
  ids,
  row,
  label,
  more,
}: {
  ids: string[];
  row: (id: string) => React.ReactNode;
  label: string;
  more?: (() => void) | undefined;
}) {
  const pages = useClientPages(ids);
  const onMore = pages.hasMore ? pages.more : more;
  return (
    <ScrollContainer
      isHorizontal
      isVisible={false}
      aria-label={label}
      className="snap-x gap-3 pb-2 md:scrollbar-thin"
    >
      <AnimatedList>
        {pages.shown.map((id) => (
          <AnimatedItem key={id} isHorizontal className="shrink-0 snap-start">
            {row(id)}
          </AnimatedItem>
        ))}
      </AnimatedList>
      {onMore && <PageEdge onMore={onMore} label="More" className="w-24 shrink-0 self-stretch" />}
    </ScrollContainer>
  );
}

/** One person as a card: who they are to you, then big follow and block buttons that each ask first. */
function PersonRow({
  id,
  relationships,
  actions,
}: {
  id: string;
  relationships: Relationships;
  actions: ReturnType<typeof useSocialActions>;
}) {
  const following = relationships.followingIds.includes(id);
  const followsYou = relationships.followerIds.includes(id);
  const blocked = relationships.blockedIds.includes(id);
  const disabled = actions.busy || !!actions.pending || !!actions.storageError;
  const button = "h-10 w-full";
  const user = useUser();
  const person = usePerson(id);
  const [blocking, setBlocking] = useState(false);
  return (
    <div className="flex min-h-48 w-60 flex-col gap-3 rounded-lg border bg-surface p-3">
      <div className="flex min-w-0 items-center gap-3">
        <PersonAvatar id={id} size="lg" />
        <div className="min-w-0">
          <p className="break-words font-semibold leading-tight">
            <PersonName id={id} />
          </p>
          <p className="mt-0.5 font-mono text-[10px] uppercase tracking-wider text-muted-foreground">
            {blocked
              ? "Blocked"
              : following && followsYou
                ? "Friends"
                : followsYou
                  ? "Follows you"
                  : following
                    ? "You follow them"
                    : "Not connected"}
          </p>
        </div>
      </div>
      <div className="mt-auto grid gap-2">
        {!blocked &&
          (following ? (
            <ConfirmAction
              label="Unfollow"
              title="Unfollow this person?"
              description={
                followsYou
                  ? "You'll no longer be friends. They keep following you, and you can follow them again later."
                  : "You can follow them again later."
              }
              disabled={disabled}
              className={button}
              onConfirm={() => actions.start({ kind: "follow", userId: id, follow: false })}
            />
          ) : (
            <Button
              size="sm"
              className={button}
              disabled={disabled}
              onClick={() => actions.start({ kind: "follow", userId: id, follow: true })}
            >
              Follow
            </Button>
          ))}
        {blocked ? (
          <ConfirmAction
            label="Unblock"
            title="Unblock this person?"
            description="They'll see your messages again and you can follow each other. Follows you had before the block aren't restored."
            disabled={disabled}
            className={button}
            onConfirm={() => actions.start({ kind: "block", userId: id, block: false })}
          />
        ) : (
          <>
            {/* The one block confirm, which also says what happens at tables you share. */}
            <Button
              size="sm"
              variant="destructive"
              className={button}
              disabled={disabled}
              onClick={() => setBlocking(true)}
            >
              Block
            </Button>
            <BlockDialog
              userId={id}
              name={person?.name ?? "this person"}
              viewerId={user.id}
              actions={actions}
              open={blocking}
              onOpenChange={setBlocking}
            />
          </>
        )}
      </div>
    </div>
  );
}
