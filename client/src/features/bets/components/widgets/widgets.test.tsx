import { render, screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { Club } from "lucide-react";
import { StatBar } from "./stat-bar";
import { MarginLine } from "./margin-line";
import { DrainRing } from "./drain-ring";
import { CardRow, PlayingCard } from "./playing-cards";
import { BetHero } from "./bet-hero";

describe("StatBar", () => {
  it("shows the number against its target and fills toward it", () => {
    render(<StatBar label="Andre Holloway assists" current={3} target={6.5} />);
    const meter = screen.getByRole("meter", { name: "Andre Holloway assists" });
    expect(meter).toHaveAttribute("aria-valuenow", "3");
    expect(meter).toHaveAttribute("aria-valuemax", "6.5");
    const fill = meter.firstElementChild as HTMLElement;
    expect(fill.style.width).toBe(`${(3 / 6.5) * 100}%`);
    expect(fill).toHaveClass("bg-primary");
  });

  it("caps the fill and turns the win color once past the target", () => {
    render(<StatBar label="Combined score" current={210} target={205.5} />);
    const fill = screen.getByRole("meter").firstElementChild as HTMLElement;
    expect(fill.style.width).toBe("100%");
    expect(fill).toHaveClass("bg-win");
  });
});

describe("MarginLine", () => {
  it("says whether the team covers its spread", () => {
    const { rerender } = render(<MarginLine team="MIL" margin={-4} spread={4.5} />);
    expect(screen.getByText(/MIL covering/)).toHaveTextContent("(spread +4.5) · MIL covering");
    rerender(<MarginLine team="MIL" margin={-6} spread={4.5} />);
    expect(screen.getByText(/not covering/)).toBeInTheDocument();
  });
});

describe("DrainRing", () => {
  it("drains by the share left and turns red when urgent", () => {
    const { container, rerender } = render(<DrainRing share={0.5} urgent={false} />);
    const ring = container.querySelectorAll("circle");
    expect(ring).toHaveLength(1);
    const around = Number(ring[0]!.getAttribute("stroke-dasharray"));
    expect(Number(ring[0]!.getAttribute("stroke-dashoffset"))).toBeCloseTo(around / 2);
    expect(ring[0]).toHaveClass("stroke-status-active");
    rerender(<DrainRing share={-1} urgent track />);
    const [track, left] = container.querySelectorAll("circle");
    expect(track).toHaveClass("stroke-foreground/15");
    expect(Number(left!.getAttribute("stroke-dashoffset"))).toBeCloseTo(around);
    expect(left).toHaveClass("stroke-loss");
  });
});

describe("playing cards", () => {
  it("draws a face, or a back for ??", () => {
    render(
      <>
        <PlayingCard code="AH" size="xl" />
        <PlayingCard code="??" size="xl" />
      </>,
    );
    expect(screen.getByLabelText("A♥")).toHaveClass("text-red-400");
    expect(screen.getByLabelText("Face-down card")).toBeInTheDocument();
  });

  it("fills a row's empty slots face down", () => {
    render(<CardRow cards={["QS", "8D", "3C"]} slots={5} size="fluid" />);
    expect(screen.getByLabelText("Cards: QS 8D 3C")).toBeInTheDocument();
    expect(screen.getAllByLabelText("Face-down card")).toHaveLength(2);
  });
});

describe("BetHero", () => {
  it("shows the mode, wager, question and a line under it", () => {
    render(
      <BetHero
        icon={Club}
        mode="Player Props"
        wager="8.25 pts"
        question="Over 6.5?"
        subtitle="NYK 119 @ OKC 121"
      />,
    );
    expect(screen.getByRole("heading", { name: "Over 6.5?" })).toBeInTheDocument();
    expect(screen.getByText("8.25 pts")).toBeInTheDocument();
    expect(screen.getByText("NYK 119 @ OKC 121")).toBeInTheDocument();
  });
});
