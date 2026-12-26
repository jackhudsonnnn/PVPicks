import { useState } from "react";
import { useInfiniteQuery, useMutation, useQueryClient } from "@tanstack/react-query";
import { Check, X } from "lucide-react";
import { toast } from "sonner";
import { Button } from "@/components/ui/button";
import { PageEdge } from "@/components/client-pages";
import { LoadingList } from "@/components/loading";
import { ScrollContainer } from "@/components/scroll-container";
import { backendErrorMessage } from "@/lib/api-client";
import { userKey } from "@/lib/query-keys";
import { useUser } from "@/features/people";
import { approveSignupRequest, declineSignupRequest, listSignupRequests } from "./api";
import { ago, stamp } from "./format";
import { SECTION_HEADING } from "./players";

/**
 * Sign-up requests (owner decision, 2026-12-23): joining needs the admin's approval. Each card is someone who signed
 * in with Google, picked a username and accepted the Terms. Let in creates their account; they find out by signing in
 * again. Decline deletes the request, and they may ask again. The server drops a request after 30 days.
 */
export function SignupRequests() {
  const user = useUser();
  const queryClient = useQueryClient();
  const key = userKey(user.id, "admin-signup-requests");
  const requests = useInfiniteQuery({
    queryKey: key,
    queryFn: ({ pageParam, signal }) => listSignupRequests(pageParam, signal),
    initialPageParam: null as string | null,
    getNextPageParam: (page) => page.nextCursor,
  });
  // Answered requests leave at once, and come back if the server refuses the answer.
  const [answered, setAnswered] = useState<string[]>([]);
  const answer = (mutation: { mutate: (id: string) => void }, id: string) => {
    setAnswered((ids) => [...ids, id]);
    mutation.mutate(id);
  };
  const putBack = (failure: Error, id: string) => {
    setAnswered((ids) => ids.filter((other) => other !== id));
    toast.error(backendErrorMessage(failure));
    refresh();
  };
  const list = (requests.data?.pages.flatMap((page) => page.items) ?? []).filter(
    (request) => !answered.includes(request.id),
  );
  const refresh = () => {
    void queryClient.invalidateQueries({ queryKey: key });
    void queryClient.invalidateQueries({ queryKey: userKey(user.id, "admin-players") });
    void queryClient.invalidateQueries({ queryKey: userKey(user.id, "admin-audit-log") });
  };
  const approve = useMutation({
    mutationFn: (id: string) => approveSignupRequest(id),
    onSuccess: (account) => {
      toast.success(`${account.username} is in. Tell them to sign in with Google.`);
      refresh();
    },
    onError: putBack,
  });
  const decline = useMutation({
    mutationFn: (id: string) => declineSignupRequest(id),
    onSuccess: refresh,
    onError: putBack,
  });
  return (
    <section className="space-y-3" aria-labelledby="signup-requests-heading">
      <div>
        <h2 id="signup-requests-heading" className={SECTION_HEADING}>
          Sign-up requests
        </h2>
        <p className="text-xs text-muted-foreground">
          New people can join only once you let them in. P2Picks doesn't tell them, so let them
          know.
        </p>
      </div>
      {requests.isPending ? (
        <LoadingList label="Loading sign-up requests" rows={1} rowClassName="h-28" />
      ) : requests.isError ? (
        <p role="alert">{backendErrorMessage(requests.error)}</p>
      ) : list.length === 0 ? (
        <p className="rounded-lg border bg-surface p-4 text-sm text-muted-foreground">
          No one is waiting to join.
        </p>
      ) : (
        <ScrollContainer
          isHorizontal
          isVisible={false}
          aria-label="Sign-up requests"
          className="snap-x gap-3 pb-2 md:scrollbar-thin"
        >
          {list.map((request) => (
            <article
              key={request.id}
              aria-label={request.username}
              className="flex w-64 shrink-0 snap-start flex-col gap-1.5 rounded-xl border bg-surface p-3 text-sm"
            >
              <p className="truncate font-semibold">{request.username}</p>
              <p className="truncate text-xs" title={request.email ?? undefined}>
                {request.email ?? "No verified email"}
              </p>
              <p className="text-xs text-muted-foreground">
                <span title={stamp(request.createdAt)}>Asked {ago(request.createdAt)}</span>
                {" · "}
                <span title={stamp(request.expiresAt)}>
                  Expires{" "}
                  {new Date(request.expiresAt).toLocaleDateString(undefined, {
                    month: "short",
                    day: "numeric",
                  })}
                </span>
              </p>
              <div className="mt-auto flex gap-2 pt-1">
                <Button
                  size="sm"
                  className="h-8 flex-1"
                  aria-label={`Let ${request.username} in`}
                  onClick={() => answer(approve, request.id)}
                >
                  <Check /> Let in
                </Button>
                <Button
                  size="sm"
                  variant="outline"
                  className="h-8 flex-1"
                  aria-label={`Decline ${request.username}`}
                  onClick={() => answer(decline, request.id)}
                >
                  <X /> Decline
                </Button>
              </div>
            </article>
          ))}
          {requests.hasNextPage && !requests.isFetchingNextPage && (
            <PageEdge
              onMore={() => void requests.fetchNextPage()}
              label="Load more"
              className="w-24 shrink-0 self-stretch"
            />
          )}
        </ScrollContainer>
      )}
    </section>
  );
}
