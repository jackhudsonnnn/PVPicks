import { fireEvent, render, screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { SendArrow } from "./send-arrow";
import { WagerChip, WindowChip } from "./ticket-chip";

describe("a suggested ticket's controls", () => {
  it("shows 4fun for a 0 wager and changes it with the form's slider", () => {
    const onChange = vi.fn();
    const { rerender } = render(
      <WagerChip cents={0} max={1000} name="Wager" onChange={onChange} />,
    );
    expect(screen.getByRole("button", { name: "Change the wager" })).toHaveTextContent("4fun");
    rerender(<WagerChip cents={300} max={1000} name="Ante" onChange={onChange} />);
    fireEvent.click(screen.getByRole("button", { name: "Change the ante" }));
    const slider = screen.getByRole("slider", { name: "Ante in points" });
    fireEvent.keyDown(slider, { key: "ArrowRight" });
    expect(onChange).toHaveBeenCalledWith(310);
  });

  it("offers the server's window choices", () => {
    const onChange = vi.fn();
    render(<WindowChip sec={60} choices={[30, 60, 300]} name="Pick window" onChange={onChange} />);
    fireEvent.click(screen.getByRole("button", { name: "Change the pick window" }));
    expect(screen.getAllByRole("tab").map((tab) => tab.textContent)).toEqual(["30s", "1m", "5m"]);
    fireEvent.click(screen.getByRole("tab", { name: "5m" }));
    expect(onChange).toHaveBeenCalledWith(300);
  });

  it("sends once: the arrow can't be tapped twice", () => {
    const onSend = vi.fn();
    render(<SendArrow label="Send to Test table" onSend={onSend} />);
    const arrow = screen.getByRole("button", { name: "Send to Test table" });
    fireEvent.click(arrow);
    fireEvent.click(arrow);
    expect(onSend).toHaveBeenCalledOnce();
    expect(arrow).toBeDisabled();
  });
});
