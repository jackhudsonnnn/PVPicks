/** Whether `value` is one of `values`: narrows an unknown search param or select value to the union it lists. */
export function oneOf<T extends string>(values: readonly T[], value: unknown): value is T {
  return typeof value === "string" && (values as readonly string[]).includes(value);
}
