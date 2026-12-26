import html from "../../../lib/html.js";
import Icon from "../../../components/Icon.js";

/**
 * Progress as a highway: a car drives from one milestone to the next.
 * Passed milestones show the answer and go back to their question.
 */
export default function Milestones({ steps, at, onGo }) {
  return html`
    <nav className="gh-road" aria-label="Questions" style=${{ "--stops": steps.length, "--at": at }}>
      ${steps.map((s, i) => {
        const state = i === at ? "now" : i < at ? "done" : "ahead";
        return html`
          <button type="button" key=${s.key} className=${`gh-stop ${state}`} disabled=${state !== "done"} aria-current=${state === "now" ? "step" : undefined} onClick=${() => onGo(s.key)}>
            <span className="gh-stone">${state === "done" ? html`<${Icon} name="check" size=${15} strokeWidth=${3.2} />` : i + 1}</span>
            <span className="gh-stop-label">${(state === "done" && s.answer) || s.label}</span>
          </button>
        `;
      })}
      <svg className="gh-car" viewBox="0 0 46 25" aria-hidden="true">
        <path className="gh-car-body" d="M2 19v-5q0-2 2.5-2.3l6-1.2q4-7 8-7h10q3.5 0 7 7l6 1.5q2.5.7 2.5 3.3v3.7z" />
        <path className="gh-car-glass" d="M14 10.5q3-4.3 5-4.3h3v4.3zM25 6.2h3.5q2 0 4.5 4.3h-8z" />
        <g><circle cx="12" cy="19.5" r="4.2" /><circle cx="12" cy="19.5" r="1.5" className="gh-hub" /></g>
        <g><circle cx="34" cy="19.5" r="4.2" /><circle cx="34" cy="19.5" r="1.5" className="gh-hub" /></g>
      </svg>
    </nav>
  `;
}
