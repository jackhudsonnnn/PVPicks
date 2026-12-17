import { describe, expect, it } from "vitest";
import { BackendError } from "./api-client";
import { shouldRetry } from "./query-client";

describe("shouldRetry", () => {
  it("retries a dropped connection or a server failure once", () => {
    expect(shouldRetry(0, new TypeError("Failed to fetch"))).toBe(true);
    expect(shouldRetry(0, new BackendError("x", 503))).toBe(true);
    expect(shouldRetry(1, new TypeError("Failed to fetch"))).toBe(false);
  });

  it("never retries a refusal or an unreadable answer", () => {
    for (const status of [400, 401, 403, 404, 409, 429])
      expect(shouldRetry(0, new BackendError("x", status))).toBe(false);
    expect(shouldRetry(0, new BackendError("The backend returned invalid JSON."))).toBe(false);
  });
});
