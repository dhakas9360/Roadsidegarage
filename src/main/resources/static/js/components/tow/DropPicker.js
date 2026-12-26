import { useEffect, useState } from "react";
import html from "../../lib/html.js";
import Button from "../Button.js";
import PlaceSearch from "../PlaceSearch.js";
import { RatingStars } from "../RatingStars.js";
import { api } from "../../api.js";
import { humanize, money } from "../../lib/format.js";

const SHOWN = 4;

/**
 * Pick where a towed vehicle goes: garages near it (those that list a price for the repair first), or any other
 * place. With `faults` it also asks what's wrong, which decides the order. Calls onPick with the request body for
 * PUT /api/tows/{id}/destination.
 */
export default function DropPicker({ booking, faults, pickLabel, busy, onPick, onClose }) {
  const [faultId, setFaultId] = useState(booking.faultType?.id || "");
  const [garages, setGarages] = useState(null);
  const [problem, setProblem] = useState(null);
  const [all, setAll] = useState(false);
  const [elsewhere, setElsewhere] = useState(false);
  const [name, setName] = useState("");
  // the garage that was just asked is where it's going now: no need to offer it again
  const current = booking.tow.garage?.id;

  useEffect(() => {
    let stale = false;
    api
      .get(`/api/tows/${booking.id}/garages${faultId ? `?faultTypeId=${faultId}` : ""}`)
      .then((list) => !stale && setGarages(list))
      .catch((err) => !stale && setProblem(err.message));
    return () => {
      stale = true;
    };
  }, [booking.id, faultId, booking.tow.proposal]);

  const pick = (where) => onPick({ ...where, faultTypeId: faultId ? Number(faultId) : null });
  const others = garages?.filter((o) => o.garage.id !== current) || [];
  const fault = faults?.find((f) => String(f.id) === String(faultId)) || booking.faultType;

  return html`
    <div className="tow-picker fade-in">
      ${faults &&
      html`
        <label className="label" htmlFor=${`tow-fault-${booking.id}`}>What's wrong with it?</label>
        <select id=${`tow-fault-${booking.id}`} className="input" value=${faultId} onChange=${(e) => setFaultId(e.target.value)}>
          <option value="">Not sure yet</option>
          <optgroup label="Workshop repairs">${faults.filter((f) => f.workshopOnly).map((f) => html`<option key=${f.id} value=${f.id}>${humanize(f.name)}</option>`)}</optgroup>
          <optgroup label="Other problems">${faults.filter((f) => !f.workshopOnly).map((f) => html`<option key=${f.id} value=${f.id}>${humanize(f.name)}</option>`)}</optgroup>
        </select>
      `}

      ${elsewhere
        ? html`
            <label className="label" htmlFor=${`tow-place-${booking.id}`} style=${{ marginTop: 14 }}>Name of the garage or place</label>
            <input id=${`tow-place-${booking.id}`} className="input" maxLength="120" placeholder="e.g. Sharma Motors" value=${name} onChange=${(e) => setName(e.target.value)} />
            <${PlaceSearch}
              id=${`tow-where-${booking.id}`}
              label="Where is it? Search, then tap the right match."
              onPick=${(p) =>
                pick({ place: { name: name.trim() || p.name, address: [p.name, p.detail].filter(Boolean).join(", ").slice(0, 255), latitude: p.lat, longitude: p.lng } })}
            />
          `
        : html`
            ${problem && html`<p className="gh-problem" role="alert">${problem}</p>`}
            ${!garages && !problem && html`<p className="hint">Looking for garages…</p>`}
            ${garages && !others.length && html`<p className="hint">No other garage on Mechloo within 100 km. Use “Somewhere else”.</p>`}
            <div className="tow-options">
              ${(all ? others : others.slice(0, SHOWN)).map(
                (o) => html`
                  <div key=${o.garage.id} className="tow-option">
                    <div className="tow-option-text">
                      <strong>${o.garage.name}</strong>
                      <span>${o.km} km by road · towing ${money(o.towPrice)}</span>
                      <span className=${o.repairPrice != null ? "tow-fixes" : ""}>
                        ${o.repairPrice != null ? `${humanize(fault?.name)}: ${fault?.workshopOnly ? "from " : ""}${money(o.repairPrice)}` : fault ? `No listed price for ${humanize(fault.name).toLowerCase()}` : ""}
                      </span>
                      <${RatingStars} value=${o.garage.rating} count=${o.garage.ratingCount || 0} />
                    </div>
                    <${Button} type="button" size="sm" disabled=${busy} onClick=${() => pick({ garageId: o.garage.id })}>${pickLabel}<//>
                  </div>
                `
              )}
            </div>
            ${others.length > SHOWN && !all && html`<${Button} type="button" size="sm" variant="ghost" onClick=${() => setAll(true)}>Show ${others.length - SHOWN} more<//>`}
          `}

      <div className="btn-row" style=${{ marginTop: 12 }}>
        ${(onClose || elsewhere) && html`<${Button} type="button" size="sm" variant="outline" onClick=${() => (elsewhere ? setElsewhere(false) : onClose())}>Back<//>`}
        ${!elsewhere && html`<${Button} type="button" size="sm" variant="outline" icon="pin" onClick=${() => setElsewhere(true)}>Somewhere else<//>`}
      </div>
    </div>
  `;
}
