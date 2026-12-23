import { useQuery } from "@tanstack/react-query";
import { userKey } from "@/lib/query-keys";
import { getRelationships, getSharedTables, listInvites } from "./api";

export function useRelationships(userId: string) {
  return useQuery({
    queryKey: userKey(userId, "relationships"),
    queryFn: ({ signal }) => getRelationships(signal),
  });
}

/** Current tables you share with `otherId`; fetched only while `enabled` (an open block confirm). */
export function useSharedTables(userId: string, otherId: string, enabled: boolean) {
  return useQuery({
    queryKey: userKey(userId, "shared-tables", otherId),
    queryFn: ({ signal }) => getSharedTables(otherId, signal),
    enabled,
  });
}

export function useInvites(userId: string) {
  return useQuery({
    queryKey: userKey(userId, "invites"),
    queryFn: ({ signal }) => listInvites(signal),
  });
}
