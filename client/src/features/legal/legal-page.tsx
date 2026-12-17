import type { ReactNode } from "react";
import { Logo } from "@/components/logo";
import { CONTACT_EMAIL, DRAFT } from "./operator";

/** A plain-language policy page, readable signed in or out. */
export function LegalPage({
  title,
  updated,
  children,
}: {
  title: string;
  updated: string;
  children: ReactNode;
}) {
  return (
    <main className="min-h-dvh bg-background px-4 py-10">
      <article className="mx-auto max-w-2xl space-y-6 text-sm leading-relaxed [&_h2]:mt-8 [&_h2]:font-display [&_h2]:text-lg [&_h2]:font-extrabold [&_h2]:uppercase [&_li]:ml-5 [&_li]:list-disc [&_p]:text-muted-foreground [&_ul]:space-y-1 [&_ul]:text-muted-foreground">
        <Logo className="justify-center" />
        <header className="space-y-1 text-center">
          <h1 className="font-display text-3xl font-extrabold uppercase">{title}</h1>
          <p className="text-xs text-muted-foreground">Last updated {updated}</p>
          {DRAFT && (
            <p role="note" className="text-xs font-semibold text-loss">
              Draft for review. Not yet in effect.
            </p>
          )}
        </header>
        {children}
        <p className="pt-6 text-center text-xs">
          <a href="/terms" className="underline">
            Terms
          </a>
          {" · "}
          <a href="/privacy" className="underline">
            Privacy Policy
          </a>
          {" · "}
          <a href="/" className="underline">
            P2Picks
          </a>
        </p>
      </article>
    </main>
  );
}

export function Contact() {
  return (
    <a href={`mailto:${CONTACT_EMAIL}`} className="underline">
      {CONTACT_EMAIL}
    </a>
  );
}
