import { afterEach, describe, expect, it } from "vitest";
import { pageTransition, viewTransition } from "./page-transitions";

const table = "/tables/123e4567-e89b-42d3-a456-426614174000";

describe("page transitions", () => {
  it("slides between tabs the way the tab bar runs", () => {
    expect(pageTransition("/", "/how-to-play")).toBe("tab-right");
    expect(pageTransition("/", "/tickets")).toBe("tab-left");
    expect(pageTransition("/preferences", "/friends")).toBe("tab-left");
  });

  it("rises into a table or the game page and settles back out", () => {
    expect(pageTransition("/", table)).toBe("deeper");
    expect(pageTransition("/", "/games")).toBe("deeper");
    expect(pageTransition(table, "/tickets")).toBe("back");
    expect(pageTransition("/games", table)).toBe("swap");
    expect(pageTransition(table, "/tables/other")).toBe("swap");
  });

  it("doesn't transition within a page or on the first load", () => {
    expect(pageTransition("/games", "/games")).toBeNull();
    expect(pageTransition(undefined, "/")).toBeNull();
  });

  afterEach(() => document.documentElement.classList.remove("reduce-motion"));

  it("gives the router the type, or false for same-page changes and reduced motion", () => {
    const types = (from: string, to: string) =>
      viewTransition.types({ fromLocation: { pathname: from }, toLocation: { pathname: to } });
    expect(types("/", "/games")).toEqual(["deeper"]);
    expect(types("/games", "/games")).toBe(false);
    document.documentElement.classList.add("reduce-motion");
    expect(types("/", "/games")).toBe(false);
  });
});
