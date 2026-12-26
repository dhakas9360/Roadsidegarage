import { useState } from "react";
import html from "../../lib/html.js";
import Layout, { Alert } from "../../components/Layout.js";
import { ConfirmButton } from "../../components/Button.js";
import Icon from "../../components/Icon.js";
import StatusBadge from "../../components/StatusBadge.js";
import { SkeletonList, EmptyState } from "../../components/Spinner.js";
import { api } from "../../api.js";
import { useRoute, navigate } from "../../router.js";
import usePages from "../../lib/usePages.js";
import useDebounced from "../../lib/useDebounced.js";
import LoadMore from "../../components/LoadMore.js";
import { ACTIVE_STATUSES, humanize, jobTitle, priceText, friendlyDate, timeAgo, FAULT_EMOJI } from "../../lib/format.js";

// "active" is every unfinished status together; the others are single statuses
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
  const [query, setQuery] = useState("");
  const search = useDebounced(query.trim());
  const pages = usePages(
    `/api/admin/bookings?${new URLSearchParams({ ...(status === "active" ? { active: "true" } : status && { status }), ...(search && { q: search }) })}`,
    { size: 50 }
  );
  const { items: bookings, loading, error, setError, update: setBookings } = pages;
  const [notice, setNotice] = useState(null);
  const [busy, setBusy] = useState(null);

  // one just cancelled leaves the "Active" list
  const shown = bookings.filter((b) => (status === "active" ? ACTIVE_STATUSES.has(b.status) : !status || b.status === status));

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
    <${Layout} title="Bookings" subtitle=${loading ? undefined : `${shown.length}${pages.hasMore ? "+" : ""} shown · newest first`}>
      <div className="field field-icon" style=${{ marginBottom: 12 }}>
        <span className="field-icon-glyph"><${Icon} name="search" size=${17} /></span>
        <input aria-label="Search bookings" value=${query} onInput=${(e) => setQuery(e.target.value)} placeholder="#12, customer, technician, garage or number plate" />
      </div>
      <div className="chips" role="tablist" aria-label="Filter by status">
        ${FILTERS.map(
          (f) => html`<button key=${f.key} type="button" role="tab" aria-selected=${status === f.key} className=${`chip ${status === f.key ? "active" : ""}`} onClick=${() => navigate(`/admin/bookings${f.key ? `?status=${f.key}` : ""}`)}>${f.label}</button>`
        )}
      </div>

      <${Alert} onClose=${() => setError(null)}>${error}<//>
      <${Alert} tone="success" onClose=${() => setNotice(null)}>${notice}<//>
      ${loading && html`<${SkeletonList} count=${4} />`}
      ${!loading && !error && shown.length === 0 && html`<div className="card"><${EmptyState} icon="receipt" title="No bookings here" subtitle=${query ? "Try a different search." : "Nothing with this status."} /></div>`}

      ${shown.map(
        (b) => html`
          <div key=${b.id} className="card fade-in">
            <div className="section-head">
              <p className="card-title">
                ${b.tow ? html`<${Icon} name="truck" size=${17} className="inline-icon" />` : FAULT_EMOJI[b.faultType?.name] || "🔧"} ${jobTitle(b)} <span className="muted">#${b.id}</span>
              </p>
              <${StatusBadge} booking=${b} />
            </div>
            <p className="card-sub ellipsis" style=${{ marginTop: 6 }}><${Icon} name="garage" size=${13} className="inline-icon" /> ${b.garage?.name || "—"}</p>
            <div className="detail-grid">
              <span className="muted">Customer</span><span>${b.customerName || "—"}${b.customerPhone ? html` · <a href=${`tel:${b.customerPhone}`}>${b.customerPhone}</a>` : ""}</span>
              <span className="muted">Technician</span><span>${b.technicianName || html`<span className="muted">Not assigned</span>`}${b.technicianPhone ? html` · <a href=${`tel:${b.technicianPhone}`}>${b.technicianPhone}</a>` : ""}</span>
              <span className="muted">Vehicle</span><span>${[b.vehicle?.model, b.vehicle?.licensePlate].filter(Boolean).join(" · ") || humanize(b.vehicle?.vehicleType?.name) || "—"}</span>
              <span className="muted">Where</span><span className="ellipsis">${b.serviceAddress || "—"}</span>
              ${b.tow && html`<span className="muted">Going to</span><span className="ellipsis">${b.tow.name || "Not picked yet"}</span>`}
              ${b.atGarage && html`<span className="muted">Towed in</span><span>Booking #${b.towedByBookingId}</span>`}
            </div>
            <div className="card-footer">
              <span className="muted">
                <strong className="price-sm">${priceText(b)}</strong> · for ${friendlyDate(b.appointmentDate)}${b.createdAt ? ` · booked ${timeAgo(b.createdAt)}` : ""}
                ${b.rating ? html`<br />Rated ${b.rating}/5${b.ratingComment ? `: “${b.ratingComment}”` : ""}` : null}
              </span>
              ${ACTIVE_STATUSES.has(b.status) &&
              html`<${ConfirmButton} size="sm" variant="danger" icon="x" loading=${busy === b.id} confirmLabel="Tap to cancel" onConfirm=${() => cancel(b)}>Cancel<//>`}
            </div>
          </div>
        `
      )}
      <${LoadMore} pages=${pages} />
    <//>
  `;
}
