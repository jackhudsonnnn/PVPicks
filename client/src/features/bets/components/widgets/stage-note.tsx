import type { ReactNode } from "react";

/** One short line of status in small caps: "5 in", "Pot 3.00". */
export function StageNote({ children }: { children: ReactNode }) {
  return (
    <p className="font-mono text-[10px] font-bold uppercase tracking-wider sm:text-xs">
      {children}
    </p>
  );
}
