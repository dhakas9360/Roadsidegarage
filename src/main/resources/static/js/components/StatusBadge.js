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

const TOW_LABELS = { UNASSIGNED: "Finding driver", ASSIGNED: "Driver assigned", IN_PROGRESS: "Driver is there" };
const AT_GARAGE_LABELS = { UNASSIGNED: "At the garage", ASSIGNED: "At the garage" };

/** With `booking`, the wording fits a tow, and a repair of a vehicle that was towed in. */
export default function StatusBadge({ booking, status = booking.status, viewer }) {
  let label = (viewer === "technician" && TECH_LABELS[status]) || LABELS[status] || status.replace("_", " ");
  if (booking?.tow) label = booking.tow.loadedAt && status === "IN_PROGRESS" ? "On the truck" : (viewer !== "technician" && TOW_LABELS[status]) || label;
  else if (booking?.atGarage) label = (viewer !== "technician" && AT_GARAGE_LABELS[status]) || label;
  if (booking?.needsTow) {
    label = "Needs towing";
    status = "PENDING"; // amber rather than the red of a cancelled booking
  }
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

const TOW_STEPS = ["Requested", "Driver", "Coming", "Garage", "Towing", "Done"].map((label) => ({ key: label, label }));
const GARAGE_STEPS = ["Arrived", "Technician", "Fixing", "Done"].map((label) => ({ key: label, label }));
const GARAGE_INDEX = { PENDING: 0, UNASSIGNED: 0, ASSIGNED: 1, IN_PROGRESS: 2, COMPLETED: 3, RATED: 3 };

function progressOf({ status, tow, atGarage }) {
  if (atGarage) return [GARAGE_STEPS, GARAGE_INDEX[status] ?? -1];
  const at = STEP_INDEX[status] ?? -1;
  if (!tow) return [STEPS, at];
  return [TOW_STEPS, at === 4 || (at === 3 && tow.loadedAt) ? at + 1 : at];
}

/** Horizontal progress tracker for a booking's lifecycle. Hidden for cancelled bookings. */
export function StatusTracker({ booking }) {
  const [steps, current] = progressOf(booking);
  if (current < 0) return null;
  const last = steps.length - 1;
  return html`
    <ol className="tracker" style=${{ gridTemplateColumns: `repeat(${steps.length}, 1fr)` }} aria-label="Booking progress">
      ${steps.map((s, i) => {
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
