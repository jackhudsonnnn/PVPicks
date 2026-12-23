import { useState } from "react";
import { Ban, Flag, MoreHorizontal, ShieldCheck } from "lucide-react";
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from "@/components/ui/alert-dialog";
import { Button } from "@/components/ui/button";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import { Textarea } from "@/components/ui/textarea";
import { SegmentedTabs } from "@/components/segmented-tabs";
import { cn } from "@/lib/utils";
import type { ReportReason } from "./api";
import { REPORT_REASONS } from "./report-rules";
import { useFormRules } from "@/lib/app-mode";
import { charCount, textProblem } from "@/lib/form-rules";
import type { useSocialActions } from "./actions";
import { useRelationships, useSharedTables } from "./queries";

export type SocialActions = ReturnType<typeof useSocialActions>;

interface ReportContext {
  tableId?: string | undefined;
  messageId?: string | undefined;
  /** A bet they proposed (reported from its Details); one of messageId or betId at most. */
  betId?: string | undefined;
  /** Shown in the dialog; the server keeps its own copy of the message. */
  messageText?: string | undefined;
}

interface SafetyProps {
  /** The person being reported or blocked. */
  userId: string;
  name: string;
  /** The viewer. */
  viewerId: string;
  actions: SocialActions;
}

export function ReportDialog({
  userId,
  name,
  viewerId,
  actions,
  context,
  open,
  onOpenChange,
}: SafetyProps & {
  context?: ReportContext | undefined;
  open: boolean;
  onOpenChange: (open: boolean) => void;
}) {
  const [reason, setReason] = useState<ReportReason>("harassment");
  const [note, setNote] = useState("");
  const [sent, setSent] = useState(false);
  const [blockOpen, setBlockOpen] = useState(false);
  const relationships = useRelationships(viewerId);
  const alreadyBlocked = relationships.data?.blockedIds.includes(userId) ?? false;
  const rules = useFormRules();
  // "Other" needs a note to say what happened; for the rest it's optional.
  const noteRule = reason === "other" ? rules?.reportNoteOther : rules?.reportNote;
  const problem = textProblem(noteRule, note);
  const busy = actions.busy || !!actions.pending || !!actions.storageError;

  function close(next: boolean) {
    onOpenChange(next);
    if (!next) {
      setSent(false);
      setNote("");
      setReason("harassment");
    }
  }

  return (
    <>
      <Dialog open={open} onOpenChange={close}>
        <DialogContent className="max-w-md">
          {sent ? (
            <>
              <DialogHeader>
                <span className="flex size-12 items-center justify-center rounded-2xl bg-primary/15 text-primary">
                  <ShieldCheck className="size-6" />
                </span>
                <DialogTitle className="font-display text-3xl font-black uppercase">
                  Report sent
                </DialogTitle>
                <DialogDescription>
                  The P2Picks team will review it. {name} won't know who reported them.
                </DialogDescription>
              </DialogHeader>
              <DialogFooter className="gap-2">
                {!alreadyBlocked && (
                  <Button
                    variant="outline"
                    onClick={() => {
                      close(false);
                      setBlockOpen(true);
                    }}
                  >
                    <Ban /> Block {name} too
                  </Button>
                )}
                <Button onClick={() => close(false)}>Done</Button>
              </DialogFooter>
            </>
          ) : (
            <>
              <DialogHeader>
                <DialogTitle className="font-display text-3xl font-black uppercase">
                  Report {name}
                </DialogTitle>
                <DialogDescription>
                  {context?.messageText
                    ? `About this ${context.betId ? "bet" : "message"}. A copy goes with your report. Reporting them again before the team reviews it updates your report.`
                    : "Tell us what's going on. Reports are private. Reporting them again before the team reviews it updates your report."}
                </DialogDescription>
              </DialogHeader>
              {context?.messageText && (
                <p className="break-words rounded-lg border bg-surface px-3 py-2 text-sm italic text-muted-foreground">
                  “{context.messageText}”
                </p>
              )}
              <div className="space-y-2">
                <SegmentedTabs<ReportReason>
                  size="sm"
                  ariaLabel="Reason"
                  tabs={REPORT_REASONS.map((r) => ({ id: r.id, label: r.label }))}
                  value={reason}
                  onChange={setReason}
                />
                <p className="text-xs text-muted-foreground">
                  {REPORT_REASONS.find((r) => r.id === reason)?.description}
                </p>
              </div>
              {reason === "settlement" && (
                <div className="space-y-1.5 rounded-lg border border-invite/50 bg-invite/10 px-3 py-2.5 text-xs leading-relaxed">
                  <p className="font-semibold">Settlement disputes are handled privately.</p>
                  <p className="text-muted-foreground">
                    Points are only a score and P2Picks can't make anyone settle, so sort it out
                    with {name} or your table's host. Report only if it turns into harassment or
                    pressure.
                  </p>
                </div>
              )}
              <div className="space-y-1">
                <Textarea
                  value={note}
                  onChange={(e) => setNote(e.target.value)}
                  maxLength={noteRule ? noteRule.max + 50 : undefined}
                  placeholder={reason === "other" ? "What happened?" : "Anything else? (optional)"}
                  aria-label="Details"
                  className="min-h-24 bg-surface"
                />
                {noteRule && (
                  <p
                    className={cn(
                      "text-right font-mono text-[10px]",
                      charCount(note) > noteRule.max ? "text-loss" : "text-muted-foreground",
                    )}
                  >
                    {charCount(note)}/{noteRule.max}
                  </p>
                )}
              </div>
              {problem && note.length > 0 && <p className="text-xs text-loss">{problem}</p>}
              <DialogFooter className="gap-2">
                <Button variant="ghost" onClick={() => close(false)}>
                  Cancel
                </Button>
                <Button
                  variant="destructive"
                  disabled={!!problem || busy}
                  onClick={() => {
                    actions.start({
                      kind: "report",
                      targetId: userId,
                      reason,
                      note: note.trim(),
                      ...(context?.tableId ? { tableId: context.tableId } : {}),
                      ...(context?.messageId ? { messageId: context.messageId } : {}),
                      ...(context?.betId ? { betId: context.betId } : {}),
                    });
                    setSent(true);
                  }}
                >
                  <Flag /> Send report
                </Button>
              </DialogFooter>
            </>
          )}
        </DialogContent>
      </Dialog>
      <BlockDialog
        userId={userId}
        name={name}
        viewerId={viewerId}
        actions={actions}
        open={blockOpen}
        onOpenChange={setBlockOpen}
      />
    </>
  );
}

/** Confirm block or unblock. Blocking is private: they aren't told. */
export function BlockDialog({
  userId,
  name,
  viewerId,
  actions,
  open,
  onOpenChange,
}: SafetyProps & { open: boolean; onOpenChange: (open: boolean) => void }) {
  const relationships = useRelationships(viewerId);
  const blocked = relationships.data?.blockedIds.includes(userId) ?? false;
  // Blocking hides their chat at tables you share, but they stay: say so before you block.
  const shared = useSharedTables(viewerId, userId, open && !blocked).data ?? 0;
  return (
    <AlertDialog open={open} onOpenChange={onOpenChange}>
      <AlertDialogContent>
        <AlertDialogHeader>
          <AlertDialogTitle>{blocked ? `Unblock ${name}?` : `Block ${name}?`}</AlertDialogTitle>
          <AlertDialogDescription>
            {blocked
              ? "You'll see their messages again. Follows between you aren't restored."
              : "They won't be told. You won't see their messages, and neither of you can add the other to a table."}
            {!blocked && shared > 0 && (
              <span className="mt-2 block">
                You're both at {shared} {shared === 1 ? "table" : "tables"}. Their chat is hidden
                there; bets and points go on.
              </span>
            )}
          </AlertDialogDescription>
        </AlertDialogHeader>
        <AlertDialogFooter>
          <AlertDialogCancel>Cancel</AlertDialogCancel>
          <AlertDialogAction
            onClick={() => actions.start({ kind: "block", userId, block: !blocked })}
          >
            {blocked ? "Unblock" : "Block"}
          </AlertDialogAction>
        </AlertDialogFooter>
      </AlertDialogContent>
    </AlertDialog>
  );
}

/** "⋯" menu with Report and Block for a person, or one of their messages. */
export function SafetyMenu({
  context,
  className,
  ...props
}: SafetyProps & { context?: ReportContext | undefined; className?: string }) {
  const [report, setReport] = useState(false);
  const [block, setBlock] = useState(false);
  const relationships = useRelationships(props.viewerId);
  const blocked = relationships.data?.blockedIds.includes(props.userId) ?? false;
  return (
    <>
      {/* Non-modal: the dialog it opens must own focus, or the two focus traps fight. */}
      <DropdownMenu modal={false}>
        <DropdownMenuTrigger asChild>
          <button
            type="button"
            aria-label={`More options for ${props.name}`}
            className={cn(
              "flex size-7 shrink-0 items-center justify-center rounded-full text-muted-foreground/60 transition-colors hover:bg-surface-raised hover:text-foreground",
              className,
            )}
          >
            <MoreHorizontal className="size-4" />
          </button>
        </DropdownMenuTrigger>
        <DropdownMenuContent align="end">
          <DropdownMenuItem onSelect={() => setReport(true)}>
            <Flag /> Report
          </DropdownMenuItem>
          <DropdownMenuItem onSelect={() => setBlock(true)}>
            <Ban /> {blocked ? "Unblock" : "Block"}
          </DropdownMenuItem>
        </DropdownMenuContent>
      </DropdownMenu>
      <ReportDialog {...props} context={context} open={report} onOpenChange={setReport} />
      <BlockDialog {...props} open={block} onOpenChange={setBlock} />
    </>
  );
}
