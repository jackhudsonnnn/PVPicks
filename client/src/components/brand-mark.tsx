import type { SVGProps } from "react";

/**
 * The P2Picks "P2" glyph, in the current text color (`fill="currentColor"`): the Home tab's icon, and the logo
 * stitched into the table's felt. Extra props (a stroke, say) go on the `<svg>`.
 */
export function BrandMark(props: SVGProps<SVGSVGElement>) {
  return (
    <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1000 1000" fill="currentColor" {...props}>
      {/* Main Upper P-Shape */}
      <path
        d="
        M 10,800
        L 235,535
        C 265,500 305,480 355,480
        L 740,480
        C 790,480 830,445 830,400
        C 830,355 790,320 740,320
        L 240,320
        C 210,320 185,330 168,348
        C 172,328 182,308 198,288
        L 285,185
        C 312,153 345,140 390,140
        L 790,140
        C 905,140 990,235 990,355
        C 990,475 905,570 790,570
        L 365,570
        C 335,570 312,582 292,606
        L 206,800
        Z
      "
      />
      {/* Bottom Right Accent Bar */}
      <path
        d="
        M 300,800
        L 395,688
        C 418,660 448,648 485,648
        L 865,648
        C 890,648 910,640 924,625
        C 918,645 906,665 890,685
        L 835,750
        C 812,778 782,800 740,800
        Z
      "
      />
    </svg>
  );
}
