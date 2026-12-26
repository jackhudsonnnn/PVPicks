/**
 * Friend and table links (domain rules, "Share links"): the share button that makes one and copies it, and what the
 * person who opens one sees (the app keeps it until someone is signed in: `opened-link.ts`).
 */
import { useEffect, type ReactNode } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useNavigate } from "@tanstack/react-router";
import { Share2 } from "lucide-react";
import { toast } from "sonner";
import { Button } from "@/components/ui/button";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";
import { AvatarStack, PersonAvatar, usePerson, useUser } from "@/features/people";
import { BackendError, backendErrorMessage, isTransient, isUnauthorized } from "@/lib/api-client";
import { copyText } from "@/lib/clipboard";
import { userKey } from "@/lib/query-keys";
import { dateTimeLabel } from "@/lib/time";
import { useLatest } from "@/lib/use-latest";
import { forgetSavedLink } from "./opened-link";
import { acceptShareLink, createShareLink, openShareLink, type ShareLink } from "./api";

/** Makes a link for one person and copies it: to join a table when given one (its host only), else to be friends. */
export function CopyLinkButton({ tableId, label }: { tableId?: string; label: string }) {
  const copy = useMutation({
    mutationFn: async () => {
      const made = createShareLink(tableId);
      const url = made.then(({ token }) => `${window.location.origin}/invite/${token}`);
      const copied = await copyText(url).then(
        () => true,
        () => false,
      );
      return { copied, url: await url, until: dateTimeLabel((await made).expiresAt) };
    },
    onSuccess: ({ copied, url, until }) => {
      const works = `It works for one person, until ${until}.`;
      if (copied)
        toast.success(tableId ? "Table invite link copied" : "Friend link copied", {
          description: works,
        });
      else
        toast("Copy this link to share it", { description: `${url} ${works}`, duration: 30_000 });
    },
    onError: (error) => {
      if (!isUnauthorized(error)) toast.error(backendErrorMessage(error));
    },
  });
  return (
    <Button
      size="icon"
      variant="ghost"
      onClick={() => copy.mutate()}
      disabled={copy.isPending}
      aria-label={label}
      title={label}
    >
      <Share2 />
    </Button>
  );
}

/**
 * What an opened link does, to accept or leave: nothing happens, and the link isn't used up, until Accept. One that
 * doesn't work says why, in the server's words, and goes away.
 */
export function OpenedLink({ token, onDone }: { token: string; onDone: () => void }) {
  const user = useUser();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const link = useQuery({
    queryKey: userKey(user.id, "share-link", token),
    queryFn: ({ signal }) => openShareLink(token, signal),
  });

  const finish = (opened: ShareLink, message: string) => {
    onDone();
    if (opened.table)
      void navigate({ to: "/tables/$tableId", params: { tableId: opened.table.id } });
    else toast.success(message, { id: token });
  };
  const accept = useMutation({
    mutationFn: () => acceptShareLink(token),
    onSuccess: () => {
      if (link.data) finish(link.data, "You're friends now.");
      // Following each other or joining changes tables, people and requests.
      void queryClient.invalidateQueries({ queryKey: userKey(user.id) });
    },
    onError: (error) => {
      if (isUnauthorized(error)) return;
      toast.error(backendErrorMessage(error), { id: token });
      if (error instanceof BackendError && error.status === 404) onDone();
    },
  });

  const latest = useLatest({ finish, onDone });
  const { data, error } = link;
  useEffect(() => {
    // Shown to this person now, so it isn't kept for whoever signs in here next.
    if (data) forgetSavedLink();
    if (error && !isUnauthorized(error)) {
      toast.error(backendErrorMessage(error), { id: token });
      // A dropped connection keeps the link for the next visit.
      if (!isTransient(error)) latest.current.onDone();
    } else if (data?.done) latest.current.finish(data, "You're already friends.");
  }, [data, error, token, latest]);

  if (!data || data.done || error) return null;
  return (
    <LinkDialog
      link={data}
      busy={accept.isPending}
      onAccept={() => accept.mutate()}
      onLeave={onDone}
    />
  );
}

function LinkDialog({
  link,
  busy,
  onAccept,
  onLeave,
}: {
  link: ShareLink;
  busy: boolean;
  onAccept: () => void;
  onLeave: () => void;
}) {
  const from = usePerson(link.fromId)?.name ?? "Someone";
  const { table } = link;
  const icon: ReactNode = table ? (
    <span className="mx-auto flex size-14 items-center justify-center rounded-2xl bg-invite/20 text-3xl sm:mx-0">
      {table.emoji}
    </span>
  ) : (
    <span className="mx-auto sm:mx-0">
      <PersonAvatar id={link.fromId} size="lg" />
    </span>
  );
  return (
    <Dialog open onOpenChange={(open) => !open && !busy && onLeave()}>
      <DialogContent>
        <DialogHeader>
          {icon}
          <DialogTitle className="break-words font-display text-3xl font-black uppercase">
            {table ? `Join ${table.name}?` : `Be friends with ${from}?`}
          </DialogTitle>
          <DialogDescription>
            {table
              ? `${from} wants you at their table. You'll see its chat and can join its bets.`
              : "You'll follow each other, so you can play at each other's tables."}
          </DialogDescription>
        </DialogHeader>
        {table && (
          <div className="flex items-center gap-2 text-xs text-muted-foreground">
            <AvatarStack ids={table.memberPreview} total={table.memberCount} max={4} />
            {table.memberCount} {table.memberCount === 1 ? "person" : "people"} at the table
          </div>
        )}
        <DialogFooter className="gap-2">
          <Button variant="outline" disabled={busy} onClick={onLeave}>
            Not now
          </Button>
          <Button disabled={busy} onClick={onAccept}>
            {table ? "Join table" : "Be friends"}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
