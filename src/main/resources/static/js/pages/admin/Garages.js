import { useState } from "react";
import html from "../../lib/html.js";
import Layout, { Alert } from "../../components/Layout.js";
import Button, { ConfirmButton } from "../../components/Button.js";
import Icon from "../../components/Icon.js";
import { RatingStars } from "../../components/RatingStars.js";
import { SkeletonList, EmptyState } from "../../components/Spinner.js";
import { api } from "../../api.js";
import { useRoute, navigate } from "../../router.js";
import usePages from "../../lib/usePages.js";
import useDebounced from "../../lib/useDebounced.js";
import LoadMore from "../../components/LoadMore.js";

const FILTERS = [
  { key: "", label: "All" },
  { key: "active", label: "Active" },
  { key: "suspended", label: "Suspended" },
  { key: "unpriced", label: "No prices" },
];
const MATCH = {
  "": () => true,
  active: (g) => !g.suspended,
  suspended: (g) => g.suspended,
  unpriced: (g) => g.pricedServices === 0,
};
const SERVER_FILTER = { "": {}, active: { suspended: "false" }, suspended: { suspended: "true" }, unpriced: { unpriced: "true" } };

export default function AdminGarages() {
  const { params } = useRoute();
  const filter = MATCH[params.get("filter")] ? params.get("filter") : "";
  const [query, setQuery] = useState("");
  const search = useDebounced(query.trim());
  const pages = usePages(`/api/admin/garages?${new URLSearchParams({ ...SERVER_FILTER[filter], ...(search && { q: search }) })}`, { size: 50 });
  const { items: garages, loading, error, setError, update: setGarages } = pages;
  const [notice, setNotice] = useState(null);
  const [busy, setBusy] = useState(null);

  const shown = garages.filter(MATCH[filter]); // one just suspended or reinstated leaves the other list

  const setSuspended = async (g, suspended) => {
    setBusy(g.id);
    setError(null);
    try {
      const updated = await api.patch(`/api/admin/garages/${g.id}/suspended`, { suspended });
      setGarages((list) => list.map((x) => (x.id === g.id ? updated : x)));
      setNotice(suspended ? `${g.name} is suspended: hidden from search, no new bookings. The owner was notified.` : `${g.name} is visible to customers again.`);
    } catch (err) {
      setError(err.message);
    } finally {
      setBusy(null);
    }
  };

  return html`
    <${Layout} title="Garages" subtitle=${loading ? undefined : `${shown.length}${pages.hasMore ? "+" : ""} shown`}>
      <div className="field field-icon" style=${{ marginBottom: 12 }}>
        <span className="field-icon-glyph"><${Icon} name="search" size=${17} /></span>
        <input aria-label="Search garages" value=${query} onInput=${(e) => setQuery(e.target.value)} placeholder="Search garage, address or owner" />
      </div>
      <div className="chips" role="tablist" aria-label="Filter garages">
        ${FILTERS.map(
          (f) => html`<button key=${f.key} type="button" role="tab" aria-selected=${filter === f.key} className=${`chip ${filter === f.key ? "active" : ""}`} onClick=${() => navigate(`/admin/garages${f.key ? `?filter=${f.key}` : ""}`)}>${f.label}</button>`
        )}
      </div>

      <${Alert} onClose=${() => setError(null)}>${error}<//>
      <${Alert} tone="success" onClose=${() => setNotice(null)}>${notice}<//>
      ${loading && html`<${SkeletonList} count=${3} />`}
      ${!loading && !error && shown.length === 0 && html`<div className="card"><${EmptyState} icon="garage" title="No garages here" subtitle=${query ? "Try a different search." : "Nothing matches this filter."} /></div>`}

      ${shown.map(
        (g) => html`
          <div key=${g.id} className=${`card fade-in ${g.suspended ? "card-muted" : ""}`}>
            <div className="person">
              <div className="page-head-icon" style=${{ width: 44, height: 44 }}><${Icon} name="garage" size=${22} /></div>
              <div style=${{ minWidth: 0, flex: 1 }}>
                <p className="card-title">${g.name}</p>
                <p className="card-sub ellipsis">${g.address}</p>
              </div>
              ${g.suspended && html`<span className="badge badge-CANCELLED"><${Icon} name="ban" size=${12} /> Suspended</span>`}
            </div>
            <p className="muted" style=${{ marginTop: 10 }}>
              <${Icon} name="user" size=${13} className="inline-icon" /> ${g.ownerUsername || "Unknown owner"}${g.ownerPhone ? ` · ${g.ownerPhone}` : ""}
            </p>
            <div className="mini-stats">
              <span><strong>${g.technicians}</strong> technician${g.technicians === 1 ? "" : "s"}</span>
              <span className=${g.pricedServices === 0 ? "warn-text" : ""}><strong>${g.pricedServices}</strong> price${g.pricedServices === 1 ? "" : "s"}</span>
              <span><strong>${g.activeBookings}</strong> active</span>
              <span><strong>${g.completedBookings}</strong> / ${g.totalBookings} done</span>
            </div>
            ${g.pricedServices === 0 && !g.suspended && html`<div className="alert alert-warning" style=${{ marginTop: 10, marginBottom: 0 }}><span className="alert-text">No prices, so customers can't find it.</span></div>`}
            <div className="card-footer">
              <${RatingStars} value=${g.rating} count=${g.ratingCount || 0} />
              ${g.suspended
                ? html`<${Button} size="sm" variant="secondary" icon="check" loading=${busy === g.id} onClick=${() => setSuspended(g, false)}>Reinstate<//>`
                : html`<${ConfirmButton} size="sm" variant="danger" icon="ban" loading=${busy === g.id} confirmLabel="Tap to suspend" onConfirm=${() => setSuspended(g, true)}>Suspend<//>`}
            </div>
          </div>
        `
      )}
      <${LoadMore} pages=${pages} />
    <//>
  `;
}
