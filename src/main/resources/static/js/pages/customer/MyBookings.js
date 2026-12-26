import { useEffect, useState } from "react";
import html from "../../lib/html.js";
import Layout, { Alert } from "../../components/Layout.js";
import Button, { ConfirmButton } from "../../components/Button.js";
import Icon from "../../components/Icon.js";
import StatusBadge, { StatusTracker } from "../../components/StatusBadge.js";
import { RatingStars } from "../../components/RatingStars.js";
import { SkeletonList, EmptyState } from "../../components/Spinner.js";
import { api } from "../../api.js";
import { navigate } from "../../router.js";
import { ACTIVE_STATUSES, humanize, isTrackable, jobTitle, localDate, priceText, friendlyDate, poll } from "../../lib/format.js";
import TrackingMap from "../../components/TrackingMap.js";
import TowPanel from "./TowPanel.js";
import { towInstead } from "./gethelp/useGetHelp.js";
import { useLive } from "../../live.js";
import usePages from "../../lib/usePages.js";
import LoadMore from "../../components/LoadMore.js";

const FILTERS = [
  { key: "active", label: "Active" },
  { key: "past", label: "Past" },
  { key: "all", label: "All" },
];

const STATUS_HINT = {
  PENDING: "We're confirming your booking…",
  UNASSIGNED: "All technicians are busy — you'll be assigned automatically as soon as one frees up.",
  ASSIGNED: "A technician is assigned. You'll be able to track them live once they set off.",
  EN_ROUTE: "Your technician is on the way.",
  IN_PROGRESS: "Your technician is working on it.",
  COMPLETED: "All done! How did it go?",
};

const TOW_HINT = {
  UNASSIGNED: "All tow drivers are busy. You'll get the next free one.",
  ASSIGNED: "A driver has your request. You'll be able to track the truck once it sets off.",
  EN_ROUTE: "Your tow truck is on the way.",
  IN_PROGRESS: "Your driver is with your vehicle.",
  COMPLETED: "Dropped off! How was the driver?",
};

const AT_GARAGE_HINT = {
  UNASSIGNED: "Your vehicle is at the garage. They start as soon as a technician is free.",
  ASSIGNED: "Your vehicle is at the garage. A technician starts on it soon.",
  IN_PROGRESS: "The garage is working on it.",
};

function hintFor(b) {
  if (b.tow) return b.tow.loadedAt && b.status === "IN_PROGRESS" ? "Your vehicle is on the truck." : TOW_HINT[b.status] || STATUS_HINT[b.status];
  return (b.atGarage && AT_GARAGE_HINT[b.status]) || STATUS_HINT[b.status];
}

/** The 4-digit code the customer reads out to confirm the job is really done. */
function CompletionCode({ code, status, tow, atGarage }) {
  const who = tow ? "driver" : atGarage ? "garage" : "technician";

  if (!code) return null;
  return html`
    <div className="otp-box">
      <div className="otp-digits" aria-label=${`Completion code ${code.split("").join(" ")}`}>
        ${code.split("").map((d, i) => html`<span key=${i}>${d}</span>`)}
      </div>
      <div className="otp-text">
        <strong>Your completion code</strong>
        ${status === "IN_PROGRESS"
          ? `Give this to the ${who} only once your vehicle is ${tow ? "dropped off" : "fixed"}.`
          : `Keep it private — share it with the ${who} only when the job is done.`}
      </div>
    </div>
  `;
}

const vehicleName = (b) => b.vehicle.model || humanize(b.vehicle.vehicleType.name);

export default function MyBookings() {
  const pages = usePages("/api/bookings/my", { isPaged: (b) => !ACTIVE_STATUSES.has(b.status) });
  const { items: bookings, loading, error, setError, reload: load } = pages;
  const [busyId, setBusyId] = useState(null);
  const [filter, setFilter] = useState(null);

  useEffect(() => {
    // the live stream refreshes instantly; this slow poll is only a safety net
    return poll(load, 60000);
  }, []);
  useLive(["booking"], () => load());

  const cancel = async (id) => {
    setBusyId(id);
    setError(null);
    try {
      await api.patch(`/api/bookings/${id}/cancel`);
      await load();
    } catch (err) {
      setError(err.message);
    } finally {
      setBusyId(null);
    }
  };

  // a visit that ended in "needs towing" stays on top that day and the next, or until something new is booked for the vehicle
  const waitsForTow = (b) => b.needsTow && b.appointmentDate >= localDate(-1) && !bookings.some((o) => o.id > b.id && o.vehicle.id === b.vehicle.id);
  const isActive = (b) => ACTIVE_STATUSES.has(b.status) || waitsForTow(b);
  const activeCount = bookings.filter(isActive).length;
  const effectiveFilter = filter ?? (activeCount > 0 ? "active" : "all");
  const visible = bookings.filter((b) =>
    effectiveFilter === "all" ? true : effectiveFilter === "active" ? isActive(b) : !isActive(b)
  );

  return html`
    <${Layout} title="My bookings" subtitle=${activeCount ? `${activeCount} in progress` : undefined}>
      <${Alert} onClose=${() => setError(null)}>${error}<//>
      ${loading && html`<${SkeletonList} count=${3} />`}

      ${!loading &&
      bookings.length === 0 &&
      html`
        <div className="card">
          <${EmptyState} icon="receipt" title="No bookings yet" subtitle="When you book a garage, you can track the technician here.">
            <${Button} block=${false} icon="search" onClick=${() => navigate("/customer/home")}>Find help<//>
          <//>
        </div>
      `}

      ${!loading &&
      bookings.length > 0 &&
      html`
        <div className="segmented" role="tablist">
          ${FILTERS.map(
            (f) => html`
              <button key=${f.key} type="button" role="tab" aria-selected=${effectiveFilter === f.key} className=${effectiveFilter === f.key ? "active" : ""} onClick=${() => setFilter(f.key)}>
                ${f.label}${f.key === "active" && activeCount > 0 ? html`<span className="tab-count">${activeCount}</span>` : null}
              </button>
            `
          )}
        </div>
        ${visible.length === 0 && html`<${EmptyState} icon="inbox" title=${effectiveFilter === "active" ? "Nothing in progress" : "No past bookings"} />`}
      `}

      ${visible.map(
        (b) => html`
          <article key=${b.id} className="card fade-in">
            <div className="card-row top">
              <div style=${{ minWidth: 0 }}>
                <p className="card-title">${jobTitle(b)}</p>
                <p className="card-sub">${b.garage.name} · ${friendlyDate(b.appointmentDate)}</p>
              </div>
              <${StatusBadge} booking=${b} />
            </div>

            <${StatusTracker} booking=${b} />
            ${hintFor(b) && html`<p className="hint" style=${{ marginTop: 10 }}>${hintFor(b)}</p>`}
            ${b.tow && ACTIVE_STATUSES.has(b.status) && html`<${TowPanel} booking=${b} onChange=${load} />`}
            ${isTrackable(b) && html`<${TrackingMap} booking=${b} />`}
            ${waitsForTow(b) &&
            html`
              <div className="tow-box ask">
                <strong className="tow-title">Your ${vehicleName(b)} needs a tow truck</strong>
                <span>Your technician couldn't fix it at the roadside. There's nothing to pay for this visit.</span>
                <${Button} type="button" icon="truck" onClick=${() => towInstead(b)}>Get a tow truck<//>
              </div>
            `}
            <${CompletionCode} code=${b.completionCode} status=${b.status} tow=${b.tow} atGarage=${b.atGarage} />

            <div className="meta-list">
              <span className="meta"><${Icon} name="car" size=${15} /> ${vehicleName(b)}${b.vehicle.licensePlate ? ` · ${b.vehicle.licensePlate}` : ""}</span>
              ${b.serviceAddress && html`<span className="meta"><${Icon} name="pin" size=${15} /> ${b.serviceAddress}</span>`}
              ${b.tow?.name && !ACTIVE_STATUSES.has(b.status) && html`<span className="meta"><${Icon} name="truck" size=${15} /> To ${b.tow.name}</span>`}
              ${b.technicianName &&
              html`
                <span className="meta">
                  <${Icon} name=${b.tow ? "user" : "wrench"} size=${15} /><span>${b.technicianName}</span>
                  ${b.technicianPhone && ACTIVE_STATUSES.has(b.status) && html`<span className="meta-sep">·</span><a href=${`tel:${b.technicianPhone}`}>${b.technicianPhone}</a>`}
                </span>
              `}
              ${b.status === "RATED" && html`<span className="meta"><${RatingStars} value=${b.rating} />${b.ratingComment && html`<span className="muted">“${b.ratingComment}”</span>`}</span>`}
            </div>

            <div className="card-footer">
              <span className="price-sm">${priceText(b)}</span>
              <div className="card-actions">
                ${b.technicianPhone &&
                ACTIVE_STATUSES.has(b.status) &&
                html`<a className="btn btn-outline btn-sm" href=${`tel:${b.technicianPhone}`}><${Icon} name="phone" size=${15} /><span>Call</span></a>`}
                ${ACTIVE_STATUSES.has(b.status) &&
                !b.tow?.loadedAt &&
                html`<${ConfirmButton} size="sm" confirmLabel="Confirm cancel" loading=${busyId === b.id} onConfirm=${() => cancel(b.id)}>Cancel<//>`}
                ${b.status === "COMPLETED" &&
                html`<${Button} size="sm" icon="star" onClick=${() => navigate(`/customer/rate?id=${b.id}${b.tow ? "&tow=1" : ""}`)}>${b.tow ? "Rate the driver" : "Rate the job"}<//>`}
              </div>
            </div>
          </article>
        `
      )}
      ${effectiveFilter !== "active" && html`<${LoadMore} pages=${pages} />`}
    <//>
  `;
}
