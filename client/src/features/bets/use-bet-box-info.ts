import { useQuery } from "@tanstack/react-query";
import { userKey } from "@/lib/query-keys";
import { useUser } from "@/features/people";
import { getBetBox } from "@/features/bets/api";

/** Whether typing a bet is offered here (the server has the models' key); undefined until the server says. */
export function useBetBoxInfo() {
  const user = useUser();
  return useQuery({
    queryKey: userKey(user.id, "bet-box"),
    queryFn: ({ signal }) => getBetBox(signal),
    staleTime: 5 * 60_000,
  }).data;
}
