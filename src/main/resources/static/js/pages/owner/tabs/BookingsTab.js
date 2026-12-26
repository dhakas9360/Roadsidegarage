import { useEffect, useState } from "react";
import html from "../../../lib/html.js";
import Button, { ConfirmButton } from "../../../components/Button.js";
import Icon from "../../../components/Icon.js";
import { Alert } from "../../../components/Layout.js";
import StatusBadge from "../../../components/StatusBadge.js";
import { RatingStars } from "../../../components/RatingStars.js";
import { SkeletonList, EmptyState } from "../../../components/Spinner.js";
import { api } from "../../../api.js";
import { ACTIVE_STATUSES, humanize, isTrackable, jobTitle, priceText, friendlyDate, poll } from "../../../lib/format.js";
import { useLive } from "../../../live.js";
import TrackingMap from "../../../components/TrackingMap.js";
import usePages from "../../../lib/usePages.js";
import LoadMore from "../../../components/LoadMore.js";

const FILTERS = [
  { key: "active", label: "Active" },
  { key: "waiting", label: "Needs technician" },
  { key: "done", label: "Done" },
  { key: "all", label: "All" },
];

const MATCH = {
  active: (b) => ACTIVE_STATUSES.has(b.status),
  waiting: (b) => b.status === "UNASSIGNED",
  done: (b) => !ACTIVE_STATUSES.has(b.status),
  all: () => true,
};

export default function BookingsTab({ garageId, onChange }) {
  const pages = usePages(`/api/bookings/garage/${garageId}`, { isPaged: (b) => !ACTIVE_STATUSES.has(b.status) });
  const { items: bookings, error, setError } = pages;
  const [summary, setSummary] = useState(null); // totals over all bookings, not just the ones loaded
  const [technicians, setTechnicians] = useState([]);
  const [picked, setPicked] = useState({});
  const [notice, setNotice] = useState(null);
  const [busyId, setBusyId] = useState(null);
  const [mapFor, setMapFor] = useState(null); // booking id whose live map is open
  const [chosenFilter, setFilter] = useState(null);

  const loadExtras = () =>
    Promise.all([api.get(`/api/bookings/garage/${garageId}/summary`), api.get(`/api/garage-members/garage/${garageId}`)])
      .then(([s, t]) => {
        setSummary(s);
        setTechnicians(t.filter((m) => m.approved));
      })
      .catch((err) => setError(err.message));
  const load = () => Promise.all([pages.reload(), loadExtras()]);

  useEffect(() => {
    loadExtras();
    return poll(() => load(), 60000);
  }, [garageId]);
  useLive(["booking"], (data, type) => {
    if (type === "reconnected" || String(data?.garageId) === String(garageId)) load();
  });

  const run = async (id, fn) => {
    setBusyId(id);
    setError(null);
    setNotice(null);
    try {
      await fn();
      await load();
      onChange?.();
    } catch (err) {
      setError(err.message);
    } finally {
      setBusyId(null);
    }
  };

  const cancel = (id) => run(id, () => api.patch(`/api/bookings/${id}/cancel`));

  const retryAutoAssign = (id) =>
    run(id, async () => {
      const result = await api.patch(`/api/bookings/${id}/reassign`);
      if (result.status === "UNASSIGNED" && result.tow) setNotice("No tow driver is free. The tow will be assigned automatically when one is.");
      else if (result.status === "UNASSIGNED") setNotice("Every technician is offline or at their job limit. The booking will be assigned automatically when someone frees up.");
    });

  const assignPicked = (id) => {
    if (!picked[id]) return setError("Pick a technician first.");
    return run(id, () => api.patch(`/api/bookings/${id}/assign?technicianId=${picked[id]}`));
  };

  // only tow drivers can take a tow
  const canDo = (b) => (b.tow ? technicians.filter((t) => t.canTow) : technicians);

  if (pages.loading || (!summary && !error)) return html`<${SkeletonList} count=${2} />`;

  const counts = summary
    ? { active: summary.active, waiting: summary.waiting, done: summary.total - summary.active, all: summary.total }
    : Object.fromEntries(FILTERS.map((f) => [f.key, bookings.filter(MATCH[f.key]).length]));
  // open on what needs attention: waiting > active > everything
  const filter = chosenFilter ?? (counts.waiting ? "waiting" : counts.active ? "active" : "all");
  const visible = bookings.filter(MATCH[filter]);

  return html`
    <${Alert} onClose=${() => setError(null)}>${error}<//>
    <${Alert} tone="info" onClose=${() => setNotice(null)}>${notice}<//>

    <div className="chips">
      ${FILTERS.map(
        (f) => html`<button key=${f.key} type="button" className=${`chip ${filter === f.key ? "active" : ""}`} onClick=${() => setFilter(f.key)}>${f.label} · ${counts[f.key]}</button>`
      )}
    </div>

    ${visible.length === 0 &&
    html`<div className="card"><${EmptyState} icon="receipt" title=${bookings.length ? "Nothing here" : "No bookings yet"} subtitle=${bookings.length ? "Try another filter." : "Bookings from nearby customers will appear here."} /></div>`}

    ${visible.map(
      (b) => html`
        <article key=${b.id} className="card fade-in">
          <div className="card-row top">
            <div style=${{ minWidth: 0 }}>
              <p className="card-title">${jobTitle(b)}</p>
              <p className="card-sub">#${b.id} · ${friendlyDate(b.appointmentDate)} · ${humanize(b.vehicle.vehicleType.name)}${b.vehicle.model ? ` ${b.vehicle.model}` : ""}</p>
            </div>
            <${StatusBadge} booking=${b} />
          </div>
          <div className="meta-list">
            <span className="meta">
              <${Icon} name="user" size=${15} /><span>${b.customerName || "Customer"}</span>
              ${b.customerPhone && html`<span className="meta-sep">·</span><a href=${`tel:${b.customerPhone}`}>${b.customerPhone}</a>`}
            </span>
            ${b.atGarage && html`<span className="meta"><${Icon} name="garage" size=${15} /> The vehicle was towed to your garage</span>`}
            ${b.serviceAddress && !b.atGarage && html`<span className="meta"><${Icon} name="pin" size=${15} /> ${b.serviceAddress}</span>`}
            ${b.tow && html`<span className="meta"><${Icon} name="truck" size=${15} /> ${b.tow.name ? `To ${b.tow.name}, ${b.tow.km} km` : "The driver will suggest a garage"}</span>`}
            ${b.needsTow && html`<span className="meta"><${Icon} name="alert" size=${15} /> Couldn't be fixed at the roadside</span>`}
            ${b.technicianName && html`<span className="meta"><${Icon} name="wrench" size=${15} /> ${b.technicianName}</span>`}
            ${b.status === "RATED" && html`<span className="meta"><${RatingStars} value=${b.rating} />${b.ratingComment && html`<span className="muted">“${b.ratingComment}”</span>`}</span>`}
          </div>

          ${isTrackable(b) &&
          html`
            <div style=${{ marginTop: 10 }}>
              <${Button} size="sm" variant="ghost" icon="navigate" onClick=${() => setMapFor(mapFor === b.id ? null : b.id)}>
                ${mapFor === b.id ? "Hide live map" : b.tow ? "Track the truck" : "Track technician"}
              <//>
            </div>
            ${mapFor === b.id && html`<${TrackingMap} booking=${b} compact />`}
          `}

          ${b.status === "UNASSIGNED" &&
          html`
            <div className="alert alert-warning" style=${{ marginTop: 12, marginBottom: 10 }}>
              <span className="alert-text">Waiting for a ${b.tow ? "tow driver" : "technician"}. Assign one now, or it'll be picked up automatically when someone frees up.</span>
            </div>
            ${canDo(b).length === 0
              ? html`<p className="hint">${b.tow ? "Nobody on your team is a tow driver. Switch that on for someone in the Team tab." : "No technicians in this garage yet — add one from the Team tab."}</p>`
              : html`
                  <div className="input-row">
                    <select className="input" aria-label="Technician" value=${picked[b.id] || ""} onChange=${(e) => setPicked({ ...picked, [b.id]: e.target.value })}>
                      <option value="">${b.tow ? "Choose driver…" : "Choose technician…"}</option>
                      ${canDo(b).map(
                        (t) => html`<option key=${t.id} value=${t.id}>${t.username || `Tech #${t.userId}`} — ${t.available ? "online" : "offline"}, ${t.activeJobs || 0} active</option>`
                      )}
                    </select>
                    <${Button} size="sm" loading=${busyId === b.id} onClick=${() => assignPicked(b.id)}>Assign<//>
                  </div>
                  <div style=${{ marginTop: 8 }}>
                    <${Button} size="sm" variant="ghost" icon="refresh" disabled=${busyId === b.id} onClick=${() => retryAutoAssign(b.id)}>Auto-assign best available<//>
                  </div>
                `}
          `}

          <div className="card-footer">
            <span className="price-sm">${priceText(b)}</span>
            ${ACTIVE_STATUSES.has(b.status) &&
            !b.tow?.loadedAt &&
            html`<${ConfirmButton} size="sm" confirmLabel="Confirm cancel" loading=${busyId === b.id} onConfirm=${() => cancel(b.id)}>Cancel booking<//>`}
          </div>
        </article>
      `
    )}
    ${(filter === "done" || filter === "all") && html`<${LoadMore} pages=${pages} />`}
  `;
}
