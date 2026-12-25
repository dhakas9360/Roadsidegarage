import html from "../lib/html.js";

/**
 * The front page picture: a car breaks down, the mechanic arrives by scooter, fixes it, both drive off.
 * All movement is CSS (see "Road scene" in styles.css); without animation it rests on the mechanic
 * having arrived. once: just the arrival, for pages people open every day.
 */
export default function RoadScene({ once }) {
  const wheel = (cx, cy, r, cls) => html`
    <g className=${cls} style=${{ transformOrigin: `${cx}px ${cy}px` }}>
      <circle cx=${cx} cy=${cy} r=${r} className="rs-tyre" />
      <circle cx=${cx} cy=${cy} r=${r * 0.45} className="rs-white" />
      <path d=${`M${cx - r * 0.45} ${cy}h${r * 0.9}M${cx} ${cy - r * 0.45}v${r * 0.9}`} className="rs-spoke" />
    </g>
  `;
  return html`
    <svg className=${`road-scene ${once ? "once" : ""}`} viewBox="0 0 640 214" preserveAspectRatio="xMidYMax slice" role="img" aria-label="A mechanic on a scooter reaches a broken-down car and gets it going again">
      <circle className="rs-sun" cx="452" cy="112" r="62" />
      <path className="rs-far" d="M0 184V140h34v-12h10q0-16 15-16t15 16h10v12h52v-20h12q0-20 20-20t20 20h12v20h70v-8h60v14h70v-22h10q0-14 13-14t13 14h10v22h54v-26h12q0-20 20-20t20 20h12v26h46v-10h80v46z" />
      <path className="rs-near" d="M0 184v-14q50-22 110-8t120-6 130 10 120-10 160 6v22z" />
      <g className="rs-stone" transform="translate(-46 0)">
        <path d="M566 184v-30q0-14 16-14t16 14v30z" className="rs-white rs-line" />
        <path d="M566 156v-2q0-14 16-14t16 14v2z" className="rs-cap" />
        <text x="582" y="171" textAnchor="middle">Mech lo</text>
      </g>
      <rect x="0" y="184" width="640" height="30" className="rs-white" />
      <rect x="0" y="183" width="640" height="7" className="rs-road" />

      <g className="rs-car">
        <g className="rs-smoke">
          <circle cx="146" cy="122" r="6" /><circle cx="152" cy="112" r="8" /><circle cx="145" cy="100" r="10" />
        </g>
        <path className="rs-white rs-line" d="M6 168v-22q0-8 8-9l22-4q16-27 28-27h40q12 0 26 27l22 6q10 3 10 12v17z" />
        <path className="rs-glass rs-line" d="M46 132q12-17 20-17h13v17zM88 115h15q8 0 18 17H88z" />
        <path className="rs-line rs-none" d="M84 135v28M92 143h9" />
        <path className="rs-hood rs-white rs-line" d="M130 133l24 6" />
        <g className="rs-hazard"><circle cx="159" cy="150" r="5" /><circle cx="9" cy="150" r="5" /></g>
        ${wheel(40, 168, 15, "rs-wheel-car")} ${wheel(128, 168, 15, "rs-wheel-car")}
        <g className="rs-fix">
          <circle cx="112" cy="78" r="19" className="rs-white rs-line" />
          <g transform="translate(101 67) scale(.92)"><path className="rs-wrench" d="M14.7 6.3a1 1 0 0 0 0 1.4l1.6 1.6a1 1 0 0 0 1.4 0l3.77-3.77a6 6 0 0 1-7.94 7.94l-6.91 6.91a2.12 2.12 0 0 1-3-3l6.91-6.91a6 6 0 0 1 7.94-7.94l-3.76 3.76z" /></g>
        </g>
      </g>

      <g className="rs-scooter">
        <rect x="-6" y="126" width="22" height="17" rx="3" className="rs-box rs-line" />
        <path className="rs-body rs-line" d="M0 168q2-24 28-24h14l6 24z" />
        <path className="rs-frame" d="M46 165h18l8-40M65 125h12" />
        <path className="rs-leg" d="M30 142l20 1 5 19" />
        <path className="rs-torso" d="M30 141l5-26" />
        <path className="rs-arm" d="M36 117l17 14 14-6" />
        <circle cx="39" cy="97" r="10" className="rs-helmet rs-line" />
        <path className="rs-line rs-none" d="M41 97h8" />
        ${wheel(14, 172, 11, "rs-wheel-scooter")} ${wheel(76, 172, 11, "rs-wheel-scooter")}
      </g>
    </svg>
  `;
}
