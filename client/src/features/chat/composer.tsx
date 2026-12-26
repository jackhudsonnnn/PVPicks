/** The chat input: text, the GIF picker (a modal that sends on tap), and the poll button. */
import { useState } from "react";
import { MessageSquareOff, SendHorizontal } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { useFormRules } from "@/lib/app-mode";
import { textProblem } from "@/lib/form-rules";
import { PollDialog } from "./poll-dialog";
import { GifDialog } from "./gif-dialog";

export function Composer({
  userId,
  canText,
  canGif,
  canPoll,
  blocked,
  text,
  setText,
  send,
  startPoll,
}: {
  /** Whose starred GIFs the picker shows. */
  userId: string;
  canText: boolean;
  canGif: boolean;
  /** Whether the table has polls on and you have the poll permission. */
  canPoll: boolean;
  blocked: boolean;
  /** The draft. Sending clears it at once; a refused message comes back to it. */
  text: string;
  setText: (text: string) => void;
  send: (message: { kind: "text"; text: string } | { kind: "gif"; gifId: string }) => void;
  startPoll: (poll: { question: string; options: string[] }) => void;
}) {
  const messageRule = useFormRules()?.chatMessage;
  const [problem, setProblem] = useState<string | null>(null);

  function submit(event: React.FormEvent) {
    event.preventDefault();
    const invalid = textProblem(messageRule, text);
    setProblem(invalid);
    if (invalid) return;
    setText("");
    send({ kind: "text", text: text.trim() });
  }

  if (!canText && !canGif && !canPoll) {
    return (
      <p className="flex items-center justify-center gap-2 border-t bg-sidebar p-4 text-center text-xs text-muted-foreground">
        <MessageSquareOff className="size-4 shrink-0" /> The host turned off chat for you at this
        table.
      </p>
    );
  }
  return (
    <div className="border-t bg-sidebar p-3">
      {problem && (
        <p role="alert" className="mb-2 text-xs text-loss">
          {problem}
        </p>
      )}
      <form onSubmit={submit} className="flex items-center gap-2">
        {canGif && (
          <GifDialog
            userId={userId}
            disabled={blocked}
            onPick={(gifId) => send({ kind: "gif", gifId })}
          />
        )}
        {canPoll && <PollDialog disabled={blocked} onCreate={startPoll} />}
        <Input
          aria-label="Message"
          placeholder={canText ? "Talk trash…" : "The host turned off texts for you"}
          value={text}
          disabled={!canText || blocked}
          onChange={(event) => setText(event.target.value)}
          className="h-11 bg-surface"
        />
        <Button
          type="submit"
          size="icon"
          className="size-11 shrink-0"
          aria-label="Send"
          disabled={!canText || blocked}
        >
          <SendHorizontal />
        </Button>
      </form>
    </div>
  );
}
