import type { OptionsRule, TextRule } from "./config-api";

/** Characters as the server counts them (code points), so an emoji is one. */
export const charCount = (text: string) => [...text].length;

/**
 * The server's sentence for what's wrong with `text`, or null when it fits (or the rules haven't loaded: the server
 * still checks on submit). Text is trimmed first, as the server trims it; pass `trim: false` for a password.
 */
export function textProblem(
  rule: TextRule | undefined,
  text: string,
  { trim = true }: { trim?: boolean } = {},
): string | null {
  if (!rule) return null;
  const value = trim ? text.trim() : text;
  const length = charCount(value);
  if (length < rule.min) return rule.tooShort;
  if (length > rule.max) return rule.tooLong;
  if (rule.pattern !== null && value && !new RegExp(`^(?:${rule.pattern})$`, "u").test(value))
    return rule.badPattern;
  return null;
}

/** Trimmed, non-blank options: what a form sends (blank rows are just unused). */
export const filledOptions = (options: string[]) =>
  options.map((option) => option.trim()).filter(Boolean);

/** The server's sentence for what's wrong with these options (blank rows ignored), in the server's order, or null. */
export function optionsProblem(rule: OptionsRule | undefined, options: string[]): string | null {
  if (!rule) return null;
  const filled = filledOptions(options);
  if (filled.length < rule.count.min) return rule.count.tooFew;
  if (filled.length > rule.count.max) return rule.count.tooMany;
  for (const option of filled) {
    const problem = textProblem(rule.each, option);
    if (problem) return problem;
  }
  const seen = new Set<string>();
  for (const option of filled) {
    const key = option.toLowerCase();
    if (seen.has(key)) return rule.duplicate;
    seen.add(key);
    if (rule.reserved.includes(key)) return rule.reservedMessage;
  }
  return null;
}
