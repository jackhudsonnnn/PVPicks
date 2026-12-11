import { useRef } from "react";

/**
 * The latest `value`, for an effect that should run only on some changes yet read everything current when it does
 * (React's effect-event pattern): the effect lists only what should trigger it and reads the rest from `.current`.
 */
export function useLatest<T>(value: T) {
  const ref = useRef(value);
  ref.current = value;
  return ref;
}
