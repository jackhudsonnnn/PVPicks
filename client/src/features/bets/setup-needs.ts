import { createContext } from "react";

/**
 * The setup fields a typed bet left to look at (the server's `needs`: game, line, stat, players, targets, question,
 * choices, wager, window, rules). Sections that hold one of them are marked.
 */
export const NeedsContext = createContext<ReadonlySet<string>>(new Set());
