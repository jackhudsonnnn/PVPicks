import { PageHeader } from "@/components/page-header";
import { useUser } from "@/features/people";
import { HomeTickets } from "@/features/bets";
import { ArchivedTables } from "./archives";
import { TableCards } from "./table-cards";

const weekday = new Intl.DateTimeFormat("en-US", { weekday: "long" });

/**
 * Home: a greeting, your tables and invitations as cards, deleted tables you can still read, and your tickets: a
 * column beside the tables from `lg`, below them on narrower screens.
 */
export function HomePage() {
  const user = useUser();
  return (
    <div className="space-y-10">
      <PageHeader eyebrow={`${weekday.format(new Date())} slate`} title={`Hey, ${user.username}`} />
      <div className="grid grid-cols-1 gap-10 lg:grid-cols-[minmax(0,1fr)_minmax(0,28rem)]">
        <div className="min-w-0 space-y-10">
          <TableCards />
          <ArchivedTables />
        </div>
        <HomeTickets />
      </div>
    </div>
  );
}
