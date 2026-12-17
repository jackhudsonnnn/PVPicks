import { type ReactNode, useState } from "react";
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
import { Textarea } from "@/components/ui/textarea";
import type { TextRule } from "@/lib/config-api";
import { charCount, textProblem } from "@/lib/form-rules";

/**
 * A button that asks to confirm first. With `note`, the confirmation also offers an optional note held to the
 * server's rule (its hint under the box, its sentence when it's too long), passed to `onConfirm` trimmed.
 * `confirmLabel` names the action on the confirm button ("Add 60"); it says Confirm without one.
 */
export function ConfirmAction({
  label,
  title,
  description,
  disabled,
  onConfirm,
  note,
  confirmLabel = "Confirm",
  variant = "outline",
  className,
}: {
  label: ReactNode;
  title: string;
  description: string;
  disabled: boolean;
  onConfirm: (note?: string) => void;
  note?: { label: string; rule: TextRule | undefined };
  confirmLabel?: string;
  variant?: "outline" | "default" | "destructive" | "ghost";
  className?: string;
}) {
  const [open, setOpen] = useState(false);
  const [text, setText] = useState("");
  const problem = note ? textProblem(note.rule, text) : null;
  const max = note?.rule?.max;
  return (
    <>
      <Button
        size="sm"
        variant={variant}
        className={className}
        disabled={disabled}
        onClick={() => setOpen(true)}
      >
        {label}
      </Button>
      <AlertDialog
        open={open}
        onOpenChange={(next) => {
          setOpen(next);
          if (!next) setText("");
        }}
      >
        <AlertDialogContent>
          <AlertDialogHeader>
            <AlertDialogTitle>{title}</AlertDialogTitle>
            <AlertDialogDescription>{description}</AlertDialogDescription>
          </AlertDialogHeader>
          {note && (
            <div className="space-y-1">
              <Textarea
                aria-label={note.label}
                placeholder={note.label}
                value={text}
                maxLength={max === undefined ? undefined : max + 50}
                onChange={(event) => setText(event.target.value)}
                className="min-h-20 bg-surface"
              />
              <p className={problem ? "text-xs text-loss" : "text-xs text-muted-foreground"}>
                {problem ??
                  (text && max !== undefined
                    ? `${charCount(text.trim())}/${max}`
                    : (note.rule?.hint ?? ""))}
              </p>
            </div>
          )}
          <AlertDialogFooter>
            <AlertDialogCancel>Cancel</AlertDialogCancel>
            <AlertDialogAction
              disabled={disabled || !!problem}
              onClick={() => {
                const trimmed = text.trim();
                onConfirm(note && trimmed ? trimmed : undefined);
                setText("");
              }}
            >
              {confirmLabel}
            </AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>
    </>
  );
}
