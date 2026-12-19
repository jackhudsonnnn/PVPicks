import { render, screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { Club } from "lucide-react";
import { LineBar, toGo } from "./line-bar";
import { arrowsLit, CoverArrows } from "./cover-arrows";
import { Scoreboard } from "./scoreboard";
import { StakeLine } from "./stake-line";
import { DrainRing } from "./drain-ring";
import { DrainFrame } from "./drain-frame";
import { CardRow, PlayingCard } from "./playing-cards";
import { BetHero } from "./bet-hero";

describe("LineBar", () => {
  it("fills toward the line and says how far it has to go", () => {
    render(<LineBar label="Andre Holloway assists" current={3} line={6.5} />);
    const meter = screen.getByRole("meter", { name: "Andre Holloway assists" });
    expect(meter).toHaveAttribute("aria-valuenow", "3");
    expect(meter).toHaveAttribute("aria-valuemax", "6.5");
    expect((meter.firstElementChild as HTMLElement).style.width).toBe(
      `${(3 / (6.5 * 1.15)) * 100}%`,
    );
    expect(screen.getByText("4 to go")).toBeInTheDocument();
    expect(screen.getByText("Line 6.5")).toBeInTheDocument();
    // One line over the bar: the label, then the number.
    expect(screen.getByText("Andre Holloway assists:").parentElement).toHaveTextContent(
      /^Andre Holloway assists:3/,
    );
  });

  it("says There once it passes", () => {
    render(<LineBar label="Combined score" current={210} line={205.5} lineLabel="Target" />);
    expect(screen.getByText("There")).toHaveClass("text-win");
    expect(screen.getByText("Target 205.5")).toBeInTheDocument();
  });

  it("counts a whole-number target as reached on it", () => {
    expect(toGo(29, 30, "target")).toBe(1);
    expect(toGo(30, 30, "target")).toBe(0);
    expect(toGo(6, 6.5)).toBe(1);
    expect(toGo(9, 6.5)).toBe(0);
    // Over a whole line means past it: 30 needs 31.
    expect(toGo(30, 30)).toBe(1);
    expect(toGo(31, 30)).toBe(0);
  });
});

describe("CoverArrows", () => {
  it("fills in the covering side and says how far the other side is from flipping", () => {
    const { rerender } = render(<CoverArrows home="MIL" away="NYK" margin={-4} spread={4.5} />);
    // MIL stops covering at a margin of -5: one more point away.
    expect(
      screen.getByRole("meter", { name: "MIL covering, NYK needs 1 point to cover" }),
    ).toBeInTheDocument();
    expect(screen.getByText("MIL +4.5").parentElement).toHaveClass("bg-primary");
    rerender(<CoverArrows home="MIL" away="NYK" margin={-6} spread={4.5} />);
    // MIL covers again from -4: two points back.
    expect(
      screen.getByRole("meter", { name: "NYK covering, MIL needs 2 points to cover" }),
    ).toBeInTheDocument();
    expect(screen.getByText("NYK -4.5").parentElement).toHaveClass("bg-primary");
    rerender(<CoverArrows home="DAL" away="LAL" margin={-11} spread={-2.5} />);
    expect(
      screen.getByRole("meter", { name: "LAL covering, DAL needs 14 points to cover" }),
    ).toBeInTheDocument();
  });

  it("shows a whole spread sitting on the margin as even, with neither side covering", () => {
    const { rerender } = render(<CoverArrows home="BOS" away="NYK" margin={3} spread={-3} />);
    expect(
      screen.getByRole("meter", { name: "Even on the spread, 1 point either way covers" }),
    ).toBeInTheDocument();
    expect(screen.getByText("BOS -3").parentElement).not.toHaveClass("bg-primary");
    expect(screen.getByText("NYK +3").parentElement).not.toHaveClass("bg-primary");
    // One more point for BOS covers; NYK then needs two to take it back.
    rerender(<CoverArrows home="BOS" away="NYK" margin={4} spread={-3} />);
    expect(
      screen.getByRole("meter", { name: "BOS covering, NYK needs 2 points to cover" }),
    ).toBeInTheDocument();
    rerender(<CoverArrows home="BOS" away="NYK" margin={1} spread={-3} />);
    expect(
      screen.getByRole("meter", { name: "NYK covering, BOS needs 3 points to cover" }),
    ).toBeInTheDocument();
  });

  it("lights more arrows the safer the cover", () => {
    expect([1, 3, 4, 7, 8, 20].map(arrowsLit)).toEqual([1, 1, 2, 2, 3, 3]);
  });
});

describe("Scoreboard", () => {
  it("shows both scores and the clock, red while live", () => {
    render(
      <Scoreboard
        away={{ abbreviation: "NYK", score: 98 }}
        home={{ abbreviation: "BOS", score: 101 }}
        status="Q4 1:22"
        live
      />,
    );
    expect(screen.getByLabelText("NYK 98 at BOS 101, Q4 1:22")).toBeInTheDocument();
    expect(screen.getByText("Q4 1:22")).toHaveClass("text-loss");
  });
});

describe("StakeLine", () => {
  it("shows your side and what comes back if you win: your points plus your share", () => {
    render(<StakeLine side="Over" inCents={500} ifWin={{ upCents: 1000 }} />);
    expect(screen.getByText("Over")).toBeInTheDocument();
    expect(screen.getByText("If you win").nextElementSibling).toHaveTextContent("+15.00");
    expect(screen.getByText("+15.00")).toHaveClass("text-win");
  });

  it("says when your side hitting would wash the bet", () => {
    render(<StakeLine side="Yes" inCents={500} ifWin={{ washes: true }} />);
    expect(screen.getByText("It washes")).toBeInTheDocument();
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

describe("DrainFrame", () => {
  it("wraps what it closes, with the clock and a short note in its top edge", () => {
    render(
      <DrainFrame share={0.5} seconds={75} label="Time left to join" note="3 in">
        <button type="button">Over</button>
      </DrainFrame>,
    );
    expect(screen.getByLabelText(/Time left to join/)).toBeInTheDocument();
    expect(screen.getByText("3 in")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Over" })).toBeInTheDocument();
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
    expect(screen.getByLabelText("A♥")).toHaveClass("text-red-600");
    expect(screen.getByLabelText("Face-down card")).toBeInTheDocument();
  });

  it("fills a row's empty slots face down", () => {
    render(<CardRow cards={["QS", "8D", "3C"]} slots={5} size="fluid" />);
    expect(screen.getByLabelText("Cards: QS 8D 3C")).toBeInTheDocument();
    expect(screen.getAllByLabelText("Face-down card")).toHaveLength(2);
  });
});

describe("BetHero", () => {
  it("shows the mode, wager and question", () => {
    render(<BetHero icon={Club} mode="Player Props" wager="8.25 pts" question="Over 6.5?" />);
    expect(screen.getByRole("heading", { name: "Over 6.5?" })).toBeInTheDocument();
    expect(screen.getByText("8.25 pts")).toBeInTheDocument();
  });
});
