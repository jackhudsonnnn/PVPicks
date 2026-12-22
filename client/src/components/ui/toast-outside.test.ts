import { describe, expect, it, vi } from "vitest";
import { keepOpenForToasts } from "./toast-outside";

function outside(target: Element) {
  return { target, preventDefault: vi.fn() };
}

describe("a tap outside an open sheet or dialog", () => {
  it("keeps it open when the tap is on a toast, and still runs the modal's own handler", () => {
    const toaster = document.createElement("section");
    toaster.setAttribute("data-sonner-toaster", "");
    const undo = document.createElement("button");
    toaster.append(undo);
    const own = vi.fn();
    const event = outside(undo);
    keepOpenForToasts(own)(event);
    expect(own).toHaveBeenCalledWith(event);
    expect(event.preventDefault).toHaveBeenCalled();
  });

  it("lets any other tap outside close it", () => {
    const event = outside(document.createElement("div"));
    keepOpenForToasts()(event);
    expect(event.preventDefault).not.toHaveBeenCalled();
  });
});
