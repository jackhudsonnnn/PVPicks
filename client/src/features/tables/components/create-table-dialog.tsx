import { useState } from "react";
import { Check, Heart, Plus } from "lucide-react";
import { Button } from "@/components/ui/button";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogHeader,
  DialogTitle,
  DialogTrigger,
} from "@/components/ui/dialog";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { SegmentedTabs } from "@/components/segmented-tabs";
import { ActionStatus } from "@/components/action-status";
import { TABLE_EMOJIS } from "@/features/tables/emojis";
import { backendErrorMessage } from "@/lib/api-client";
import { PeopleRow, PersonCard, useUser } from "@/features/people";
import { useRelationships } from "@/features/social";
import { useTableActions } from "@/features/tables/actions";
import { useFormRules } from "@/lib/app-mode";
import { charCount, textProblem } from "@/lib/form-rules";
import { useNewcomer } from "@/features/tables/newcomer";
import { wholePointsCents } from "@/features/tables/rules";
import { FindFriendsDialog } from "@/components/find-friends-dialog";

/** "New table": name, icon, starting points, and people who follow you to ask along. */
export function CreateTableDialog() {
  const user = useUser();
  const relationships = useRelationships(user.id);
  const [open, setOpen] = useState(false);
  const newcomer = useNewcomer(user.id);
  const actions = useTableActions();
  const [name, setName] = useState("");
  const [emoji, setEmoji] = useState(TABLE_EMOJIS[0]!);
  // No default: the host always chooses what everyone starts with (owner decision, 2026-12-22).
  const [start, setStart] = useState("");
  const [members, setMembers] = useState<string[]>([]);
  const [problem, setProblem] = useState<string | null>(null);
  const blocked = actions.busy || !!actions.pending || !!actions.storageError;
  const candidates = relationships.data?.followerIds ?? [];
  const friendIds = new Set(relationships.data?.followingIds ?? []);
  const nameRule = useFormRules()?.tableName;
  const length = charCount(name.trim());

  function submit(event: React.FormEvent) {
    event.preventDefault();
    const startingPointsCents = wholePointsCents(start);
    const invalid =
      textProblem(nameRule, name) ??
      (startingPointsCents === null ? "Enter the starting points as a whole number." : null);
    setProblem(invalid);
    if (invalid || startingPointsCents === null) return;
    actions.start({
      kind: "create",
      name: name.trim(),
      emoji,
      startingPointsCents,
      memberIds: members,
    });
    setName("");
    setStart("");
    setMembers([]);
    setOpen(false);
  }

  return (
    <>
      <ActionStatus
        actions={actions}
        pendingText="A table change may not have been saved."
        checkText="Check your tables first."
      />
      {newcomer && <FindFriendsDialog open={open} onOpenChange={setOpen} />}
      <Dialog open={open && !newcomer} onOpenChange={setOpen}>
        <DialogTrigger asChild>
          <Button variant="outline" disabled={blocked}>
            <Plus /> New table
          </Button>
        </DialogTrigger>
        <DialogContent>
          <DialogHeader>
            <DialogTitle className="font-display text-3xl font-black uppercase">
              New table
            </DialogTitle>
            <DialogDescription>
              Each person's invite settings decide whether they join right away or get an
              invitation.
            </DialogDescription>
          </DialogHeader>
          <form className="min-w-0 space-y-4" onSubmit={submit}>
            <fieldset disabled={blocked} className="min-w-0 space-y-4">
              <div className="space-y-1">
                <div className="flex items-baseline justify-between">
                  <Label htmlFor="table-name">Table name</Label>
                  {nameRule && (
                    <span
                      className={
                        length > nameRule.max
                          ? "font-mono text-xs text-loss"
                          : "font-mono text-xs text-muted-foreground"
                      }
                    >
                      {length}/{nameRule.max}
                    </span>
                  )}
                </div>
                <Input
                  id="table-name"
                  value={name}
                  onChange={(event) => setName(event.target.value)}
                />
              </div>
              <div className="space-y-1">
                <Label htmlFor="table-start">Starting points</Label>
                <Input
                  id="table-start"
                  inputMode="numeric"
                  placeholder="Points"
                  value={start}
                  onChange={(event) => setStart(event.target.value)}
                  aria-describedby="table-start-hint"
                  className="max-w-40"
                />
                <p id="table-start-hint" className="text-xs text-muted-foreground">
                  What everyone here starts with. You can top players up and settle the table later.
                </p>
              </div>
              <div className="space-y-1">
                <p className="text-sm font-medium">Icon</p>
                <SegmentedTabs
                  size="sm"
                  ariaLabel="Table icon"
                  tabs={TABLE_EMOJIS.map((option) => ({ id: option, label: option }))}
                  value={emoji}
                  onChange={setEmoji}
                />
              </div>
              <div className="space-y-2">
                <p className="text-sm font-medium">Add people who follow you</p>
                {relationships.isError ? (
                  <p role="alert">{backendErrorMessage(relationships.error)}</p>
                ) : candidates.length === 0 ? (
                  <p className="text-sm text-muted-foreground">
                    Nobody follows you yet. You can add members later from the table.
                  </p>
                ) : (
                  <PeopleRow
                    ids={candidates}
                    label="People who follow you"
                    row={(id) => {
                      const picked = members.includes(id);
                      return (
                        <PersonCard
                          id={id}
                          size="sm"
                          selected={picked}
                          status={
                            friendIds.has(id) ? (
                              <>
                                <Heart className="size-3 text-primary" /> Friend
                              </>
                            ) : (
                              "Follows you"
                            )
                          }
                        >
                          <Button
                            type="button"
                            size="sm"
                            variant={picked ? "default" : "outline"}
                            className="h-9 w-full"
                            aria-pressed={picked}
                            onClick={() =>
                              setMembers(
                                picked ? members.filter((m) => m !== id) : [...members, id],
                              )
                            }
                          >
                            {picked ? (
                              <>
                                <Check /> Added
                              </>
                            ) : (
                              <>
                                <Plus /> Add
                              </>
                            )}
                          </Button>
                        </PersonCard>
                      );
                    }}
                  />
                )}
              </div>
              {problem && (
                <p role="alert" className="text-sm text-loss">
                  {problem}
                </p>
              )}
              <Button type="submit" className="w-full">
                Create table
              </Button>
            </fieldset>
          </form>
        </DialogContent>
      </Dialog>
    </>
  );
}
