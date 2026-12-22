import { createElement } from "react";
import { render } from "@testing-library/react";
import { toast, Toaster } from "sonner";
import { afterEach, beforeEach, vi } from "vitest";
import "@testing-library/jest-dom/vitest";
import { resetTestUser } from "./signed-in";

// A view rendered on its own (not inside the app's <SignedInUser>) sees the test's signed-in account
// (`signInForTests`, the fixture player by default) instead of failing.
vi.mock("@/features/people/session", async (importOriginal) => {
  const real = await importOriginal<typeof import("@/features/people/session")>();
  const { testUser } = await import("./signed-in");
  return {
    ...real,
    useUser: () => {
      try {
        return real.useUser();
      } catch {
        return testUser();
      }
    },
  };
});

// Forms read the server's rules from GET /config; tests get the same rules without a request.
vi.mock("@/lib/app-mode", async (importOriginal) => {
  const real = await importOriginal<typeof import("@/lib/app-mode")>();
  const { testFormRules } = await import("./form-rules");
  return { ...real, useFormRules: () => testFormRules };
});

// The app's toasts, so tests can find what users are told (outcomes are toasts, not inline text).
beforeEach(() => {
  render(createElement(Toaster));
});
afterEach(() => {
  toast.dismiss?.();
  resetTestUser();
});

globalThis.ResizeObserver = class {
  observe() {}
  unobserve() {}
  disconnect() {}
};
// jsdom lays nothing out, so nothing is ever on screen: lists that load more or time what's seen just wait.
globalThis.IntersectionObserver = class {
  readonly root = null;
  readonly rootMargin = "0px";
  readonly thresholds = [];
  observe() {}
  unobserve() {}
  disconnect() {}
  takeRecords() {
    return [];
  }
};

Object.defineProperty(window, "scrollTo", {
  writable: true,
  value: () => {},
});

Object.defineProperty(window, "matchMedia", {
  writable: true,
  value: (query: string) => ({
    matches: false,
    media: query,
    onchange: null,
    addListener: () => {},
    removeListener: () => {},
    addEventListener: () => {},
    removeEventListener: () => {},
    dispatchEvent: () => {},
  }),
});

// Node 22+ defines its own `localStorage` global, which shadows jsdom's and is unusable without
// --localstorage-file. Replace it with an in-memory Storage so browser storage code runs in tests.
if (!(globalThis.localStorage as Storage | undefined)?.setItem) {
  class MemoryStorage implements Storage {
    #items = new Map<string, string>();
    get length() {
      return this.#items.size;
    }
    clear() {
      this.#items.clear();
    }
    getItem(key: string) {
      return this.#items.get(key) ?? null;
    }
    key(index: number) {
      return [...this.#items.keys()][index] ?? null;
    }
    removeItem(key: string) {
      this.#items.delete(key);
    }
    setItem(key: string, value: string) {
      this.#items.set(key, String(value));
    }
  }
  Object.defineProperty(globalThis, "localStorage", {
    configurable: true,
    writable: true,
    value: new MemoryStorage(),
  });
}

// Components never open real WebSockets in tests; realtime.test.ts injects its own fake client.
vi.mock("@stomp/stompjs", () => ({
  ReconnectionTimeMode: { LINEAR: 0, EXPONENTIAL: 1 },
  Client: class {
    connected = false;
    brokerURL = "";
    activate() {}
    deactivate() {
      return Promise.resolve();
    }
    subscribe() {
      return { id: "inert", unsubscribe() {} };
    }
  },
}));

// Radix Select uses pointer capture and scrollIntoView, which jsdom doesn't implement.
Element.prototype.hasPointerCapture ??= () => false;
Element.prototype.releasePointerCapture ??= () => {};
Element.prototype.scrollIntoView ??= () => {};
