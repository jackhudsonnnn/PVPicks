import type { ReactNode } from "react";
import { AnimatedItem, AnimatedList } from "@/components/animated-list";
import { PageEdge } from "@/components/client-pages";
import { ScrollContainer } from "@/components/scroll-container";
import { useClientPages } from "@/components/use-client-pages";
import { cn } from "@/lib/utils";
import { PersonAvatar } from "./avatar";
import { PersonName } from "./person-name";
import { usePerson } from "./use-person";

/**
 * One person as a card: avatar, name, who they are to you (`status`), then the place's own buttons (`children`):
 * follow and block on the Friends page, Add on the Host tab, a pick at table creation. `size` "sm" is the narrower
 * card for one button; `selected` rings it (a pick).
 */
export function PersonCard({
  id,
  status,
  children,
  size = "md",
  selected = false,
}: {
  id: string;
  status: ReactNode;
  children?: ReactNode;
  size?: "md" | "sm";
  selected?: boolean;
}) {
  // Named for screen readers, so its buttons ("Add", "Follow") say whose card they're on.
  const name = usePerson(id)?.name;
  return (
    <div
      role="group"
      aria-label={name}
      className={cn(
        "flex flex-col gap-3 rounded-lg border bg-surface p-3",
        size === "md" ? "min-h-48 w-60" : "w-44",
        selected && "border-primary ring-1 ring-primary",
      )}
    >
      <div className="flex min-w-0 items-center gap-3">
        <PersonAvatar id={id} size={size === "md" ? "lg" : "md"} />
        <div className="min-w-0">
          {/* One line in every card, so a row of cards stays one height; the full name is the hover title. */}
          <p className="truncate font-semibold leading-tight" title={name}>
            <PersonName id={id} />
          </p>
          <p className="mt-0.5 flex items-center gap-1 font-mono text-[10px] uppercase tracking-wider text-muted-foreground">
            {status}
          </p>
        </div>
      </div>
      {children && <div className="mt-auto grid gap-2">{children}</div>}
    </div>
  );
}

/**
 * People as a sideways row of cards. Long lists mount 20 cards at a time and add more as you scroll toward the end;
 * `more` loads the next server page instead (search).
 */
export function PeopleRow({
  ids,
  row,
  label,
  more,
}: {
  ids: string[];
  row: (id: string) => ReactNode;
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
