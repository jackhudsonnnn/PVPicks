import type { Standing, Table } from "./api";
import type { TableIntent } from "./actions";

/**
 * The table as the host just left it: changes on their way to the server show at once, in the order they were made,
 * and the server's answer replaces them (a refusal puts the old state back, with the server's message). Each one is
 * safe to lay over data that already has it. Points never change here: those numbers are always the server's.
 */
export function withSentChanges(table: Table, sending: readonly TableIntent[]): Table {
  return sending.reduce<Table>((shown, intent) => {
    if (!("tableId" in intent) || intent.tableId !== table.id) return shown;
    switch (intent.kind) {
      case "add":
        return { ...shown, memberIds: [...new Set([...shown.memberIds, ...intent.userIds])] };
      case "remove":
        return { ...shown, memberIds: shown.memberIds.filter((id) => id !== intent.userId) };
      case "permission": {
        const others = (shown.disabledPermissions[intent.userId] ?? []).filter(
          (permission) => permission !== intent.permission,
        );
        return {
          ...shown,
          disabledPermissions: {
            ...shown.disabledPermissions,
            [intent.userId]: intent.enabled ? others : [...others, intent.permission],
          },
        };
      }
      case "settings": {
        const { kind: _kind, tableId: _tableId, ...change } = intent;
        // Only the settings being changed are in it, never undefined.
        return { ...shown, ...change } as Table;
      }
      default:
        return shown;
    }
  }, table);
}

/** Standings with the Settled ticks on their way. */
export function withSentTicks(standings: Standing[], sending: readonly TableIntent[]): Standing[] {
  const ticks = new Map(
    sending.flatMap((intent) =>
      intent.kind === "settled" ? [[intent.standingId, intent.settled] as const] : [],
    ),
  );
  return standings.map((standing) => {
    const settled = ticks.get(standing.id);
    return settled === undefined ? standing : { ...standing, settled };
  });
}
