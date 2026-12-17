import { render, screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { Countdown, PickFuse } from "./countdown";

describe("Countdown", () => {
  it("reads the time left and turns red for the last 15 seconds", () => {
    const { rerender } = render(<Countdown seconds={90} label="Time left to change your pick" />);
    const timer = screen.getByRole("timer", { name: "Time left to change your pick" });
    expect(timer).toHaveTextContent("1:30");
    expect(timer).not.toHaveClass("text-loss");
    rerender(<Countdown seconds={15} label="Time left to change your pick" />);
    expect(screen.getByRole("timer")).toHaveTextContent("0:15");
    expect(screen.getByRole("timer")).toHaveClass("text-loss");
  });

  it("stays on 0:00 at zero, never a word, and never counts below it", () => {
    render(<Countdown seconds={-3} label="Time left to join" />);
    const timer = screen.getByRole("timer", { name: "Time left to join" });
    expect(timer).toHaveTextContent("0:00");
    expect(timer).toHaveClass("text-loss");
  });
});

describe("PickFuse", () => {
  it("lights the share of the window left, red near the end, and is a plain tear line otherwise", () => {
    const { container, rerender } = render(<PickFuse left={0.4} seconds={120} />);
    const lit = container.querySelector<HTMLElement>(".fuse");
    expect(lit?.style.width).toBe("40%");
    expect(lit).toHaveClass("text-status-active");
    rerender(<PickFuse left={0.05} seconds={9} />);
    expect(container.querySelector(".fuse")).toHaveClass("text-loss");
    rerender(<PickFuse left={null} />);
    expect(container.querySelector(".fuse")).toBeNull();
    expect(container.querySelector(".perforation")).not.toBeNull();
  });
});
