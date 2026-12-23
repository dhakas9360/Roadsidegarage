import { useEffect, useMemo, useState } from "react";
import html from "../../lib/html.js";
import Layout, { Alert } from "../../components/Layout.js";
import { ConfirmButton } from "../../components/Button.js";
import Icon from "../../components/Icon.js";
import StatusBadge from "../../components/StatusBadge.js";
import { SkeletonList, EmptyState } from "../../components/Spinner.js";
import { api } from "../../api.js";
import { useRoute, navigate } from "../../router.js";
import { ACTIVE_STATUSES, humanize, money, friendlyDate, timeAgo, FAULT_EMOJI } from "../../lib/format.js";

// "active" is a client-side group; the others are single statuses the server filters on
const FILTERS = [
  { key: "", label: "All" },
  { key: "active", label: "Active" },
  { key: "UNASSIGNED", label: "Waiting" },
  { key: "EN_ROUTE", label: "On the way" },
  { key: "COMPLETED", label: "Completed" },
  { key: "RATED", label: "Rated" },
  { key: "CANCELLED", label: "Cancelled" },
];

export default function AdminBookings() {
  const { params } = useRoute();
  const status = FILTERS.some((f) => f.key === params.get("status")) ? params.get("status") : "";
  const [bookings, setBookings] = useState(null);
  const [query, setQuery] = useState("");
  const [error, setError] = useState(null);
  const [notice, setNotice] = useState(null);
  const [busy, setBusy] = useState(null);

  useEffect(() => {
    setBookings(null);
    const serverStatus = status && status !== "active" ? `?status=${status}` : "";
    api.get(`/api/admin/bookings${serverStatus}`).then(setBookings).catch((err) => setError(err.message));
  }, [status]);

  const shown = useMemo(() => {
    const q = query.trim().toLowerCase().replace(/^#/, "");
    return (bookings || [])
      .filter((b) => status !== "active" || ACTIVE_STATUSES.has(b.status))
      .filter(
        (b) =>
          !q ||
          String(b.id) === q ||
          [b.customerName, b.technicianName, b.garage?.name, b.vehicle?.licensePlate].some((v) => v && v.toLowerCase().includes(q))
      );
  }, [bookings, status, query]);

  const cancel = async (b) => {
    setBusy(b.id);
    setError(null);
    try {
      const updated = await api.patch(`/api/admin/bookings/${b.id}/cancel`);
      setBookings((list) => list.map((x) => (x.id === b.id ? { ...x, ...updated } : x)));
      setNotice(`Booking #${b.id} was cancelled. The customer, garage and technician were notified.`);
    } catch (err) {
      setError(err.message);
    } finally {
      setBusy(null);
    }
  };

  return html`
    <${Layout} title="Bookings" subtitle=${bookings ? `${shown.length} shown · newest first` : undefined}>
      <div className="field field-icon" style=${{ marginBottom: 12 }}>
        <span className="field-icon-glyph"><${Icon} name="search" size=${17} /></span>
        <input aria-label="Search bookings" value=${query} onInput=${(e) => setQuery(e.target.value)} placeholder="Booking #, customer, technician, garage, plate" />
      </div>
      <div className="chips" role="tablist" aria-label="Filter by status">
        ${FILTERS.map(
          (f) => html`<button key=${f.key} type="button" role="tab" aria-selected=${status === f.key} className=${`chip ${status === f.key ? "active" : ""}`} onClick=${() => navigate(`/admin/bookings${f.key ? `?status=${f.key}` : ""}`)}>${f.label}</button>`
        )}
      </div>

      <${Alert} onClose=${() => setError(null)}>${error}<//>
      <${Alert} tone="success" onClose=${() => setNotice(null)}>${notice}<//>
      ${!bookings && !error && html`<${SkeletonList} count=${4} />`}
      ${bookings && shown.length === 0 && html`<div className="card"><${EmptyState} icon="receipt" title="No bookings here" subtitle=${query ? "Try a different search." : "Nothing with this status."} /></div>`}

      ${shown.map(
        (b) => html`
          <div key=${b.id} className="card fade-in">
            <div className="section-head">
              <p className="card-title">
                ${FAULT_EMOJI[b.faultType?.name] || "🔧"} ${humanize(b.faultType?.name)} <span className="muted">#${b.id}</span>
              </p>
              <${StatusBadge} status=${b.status} />
            </div>
            <p className="card-sub ellipsis" style=${{ marginTop: 6 }}><${Icon} name="garage" size=${13} className="inline-icon" /> ${b.garage?.name || "—"}</p>
            <div className="detail-grid">
              <span className="muted">Customer</span><span>${b.customerName || "—"}${b.customerPhone ? html` · <a href=${`tel:${b.customerPhone}`}>${b.customerPhone}</a>` : ""}</span>
              <span className="muted">Technician</span><span>${b.technicianName || html`<span className="muted">Not assigned</span>`}${b.technicianPhone ? html` · <a href=${`tel:${b.technicianPhone}`}>${b.technicianPhone}</a>` : ""}</span>
              <span className="muted">Vehicle</span><span>${[b.vehicle?.model, b.vehicle?.licensePlate].filter(Boolean).join(" · ") || humanize(b.vehicle?.vehicleType?.name) || "—"}</span>
              <span className="muted">Where</span><span className="ellipsis">${b.serviceAddress || "—"}</span>
            </div>
            <div className="card-footer">
              <span className="muted">
                <strong className="price-sm">${money(b.quotedPrice)}</strong> · for ${friendlyDate(b.appointmentDate)}${b.createdAt ? ` · booked ${timeAgo(b.createdAt)}` : ""}
                ${b.rating ? html`<br />Rated ${b.rating}/5${b.ratingComment ? `: “${b.ratingComment}”` : ""}` : null}
              </span>
              ${ACTIVE_STATUSES.has(b.status) &&
              html`<${ConfirmButton} size="sm" variant="danger" icon="x" loading=${busy === b.id} confirmLabel="Tap to cancel" onConfirm=${() => cancel(b)}>Cancel<//>`}
            </div>
          </div>
        `
      )}
    <//>
  `;
}
