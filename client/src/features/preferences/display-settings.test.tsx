import { fireEvent, render, screen } from "@testing-library/react";
import { beforeEach, describe, expect, it } from "vitest";
import { SHARED_KEYS } from "@/lib/storage-keys";
import { DisplaySettings } from "./display-settings";
import { FELTS } from "./felts";
import { SettingsProvider } from "./settings-provider";

const renderSettings = () =>
  render(
    <SettingsProvider>
      <DisplaySettings />
    </SettingsProvider>,
  );

describe("felt color", () => {
  beforeEach(() => {
    localStorage.clear();
    document.documentElement.removeAttribute("style");
  });

  it("offers every color, dark grey first and picked, and colors the felt with the one picked", () => {
    renderSettings();
    expect(FELTS).toHaveLength(5);
    expect(new Set(FELTS.map((f) => f.id)).size).toBe(5);
    // No color brightens the cloth past what keeps the felt's white text readable.
    expect(FELTS.every((f) => f.lift <= 0.12)).toBe(true);
    expect(FELTS[0]?.name).toBe("Dark grey");
    expect(screen.getByRole("button", { name: "Dark grey" })).toHaveAttribute(
      "aria-pressed",
      "true",
    );
    expect(document.documentElement.style.getPropertyValue("--felt-c")).toBe("0");

    fireEvent.click(screen.getByRole("button", { name: "Royal blue" }));
    expect(screen.getByRole("button", { name: "Royal blue" })).toHaveAttribute(
      "aria-pressed",
      "true",
    );
    expect(screen.getByText("Royal blue", { selector: "span" })).toBeInTheDocument();
    expect(document.documentElement.style.getPropertyValue("--felt-h")).toBe("262");
    expect(document.documentElement.style.getPropertyValue("--felt-c")).toBe("0.14");
    expect(JSON.parse(localStorage.getItem(SHARED_KEYS.display) ?? "{}")).toMatchObject({
      felt: "royal",
    });
  });

  it("falls back to dark grey for a saved color that no longer exists", () => {
    localStorage.setItem(SHARED_KEYS.display, JSON.stringify({ felt: "neon" }));
    renderSettings();
    expect(screen.getByRole("button", { name: "Dark grey" })).toHaveAttribute(
      "aria-pressed",
      "true",
    );
    expect(document.documentElement.style.getPropertyValue("--felt-c")).toBe("0");
  });
});
