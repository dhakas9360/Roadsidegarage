import html from "../lib/html.js";
import Icon from "./Icon.js";

const LABELS = {
  PENDING: "Pending",
  UNASSIGNED: "Finding technician",
  ASSIGNED: "Technician assigned",
  EN_ROUTE: "On the way",
  IN_PROGRESS: "In progress",
  COMPLETED: "Completed",
  RATED: "Rated",
  CANCELLED: "Cancelled",
};

// wording from the technician's point of view
const TECH_LABELS = { ASSIGNED: "New job", EN_ROUTE: "Driving there", RATED: "Rated by customer" };

export default function StatusBadge({ status, viewer }) {
  const label = (viewer === "technician" && TECH_LABELS[status]) || LABELS[status] || status.replace("_", " ");
  return html`<span className=${`badge badge-${status}`}><span className="badge-dot"></span>${label}</span>`;
}

const STEPS = [
  { key: "REQUESTED", label: "Requested" },
  { key: "ASSIGNED", label: "Assigned" },
  { key: "EN_ROUTE", label: "On the way" },
  { key: "IN_PROGRESS", label: "Fixing" },
  { key: "DONE", label: "Done" },
];

const STEP_INDEX = { PENDING: 0, UNASSIGNED: 0, ASSIGNED: 1, EN_ROUTE: 2, IN_PROGRESS: 3, COMPLETED: 4, RATED: 4 };

/** Horizontal progress tracker for a booking's lifecycle. Hidden for cancelled bookings. */
export function StatusTracker({ status }) {
  const current = STEP_INDEX[status] ?? -1;
  if (current < 0) return null;
  const last = STEPS.length - 1;
  return html`
    <ol className="tracker" style=${{ gridTemplateColumns: `repeat(${STEPS.length}, 1fr)` }} aria-label="Booking progress">
      ${STEPS.map((s, i) => {
        const state = i < current || (i === current && current === last) ? "done" : i === current ? "current" : "todo";
        return html`
          <li key=${s.key} className=${`tracker-step ${state}`} aria-current=${state === "current" ? "step" : undefined}>
            <span className="tracker-dot">${state === "done" ? html`<${Icon} name="check" size=${12} strokeWidth=${3} />` : null}</span>
            <span className="tracker-label">${s.label}</span>
          </li>
        `;
      })}
    </ol>
  `;
}
