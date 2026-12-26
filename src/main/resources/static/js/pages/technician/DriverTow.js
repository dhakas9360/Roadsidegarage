import { useEffect, useState } from "react";
import html from "../../lib/html.js";
import Button from "../../components/Button.js";
import Icon from "../../components/Icon.js";
import DropPicker from "../../components/tow/DropPicker.js";
import YesList from "../../components/tow/YesList.js";
import { api } from "../../api.js";
import { mapsLink, money } from "../../lib/format.js";

/** What the tow driver does at the vehicle: suggest a garage, wait for both answers, load it, take it there. */
export default function DriverTow({ booking, onChange }) {
  const { tow } = booking;
  const [faults, setFaults] = useState([]);
  const [changing, setChanging] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState(null);

  useEffect(() => {
    api.get("/api/fault-types").then(setFaults).catch(() => {});
  }, []);

  // reload after a refusal too: it usually means the customer or the garage just changed something
  const send = async (call) => {
    setBusy(true);
    setError(null);
    try {
      await call();
      setChanging(false);
    } catch (err) {
      setError(err.message);
    }
    await onChange();
    setBusy(false);
  };

  const problem = error && html`<p className="gh-problem" role="alert">${error}</p>`;
  const directions = tow.name && mapsLink(tow.latitude, tow.longitude);
  const contact = html`
    <div className="btn-row">
      ${tow.garagePhone && html`<a className="btn btn-outline btn-sm" href=${`tel:${tow.garagePhone}`}><${Icon} name="phone" size=${15} /><span>Call garage</span></a>`}
      ${directions && html`<a className="btn btn-outline btn-sm" href=${directions} target="_blank" rel="noopener"><${Icon} name="navigate" size=${15} /><span>Directions</span></a>`}
    </div>
  `;

  if (tow.loadedAt) {
    return html`
      <div className="tow-box">
        <strong className="tow-title">Take it to ${tow.name}</strong>
        ${tow.address && html`<span>${tow.address}</span>`}
        ${contact}
      </div>
    `;
  }
  if (!tow.name || changing) {
    return html`
      <div className="tow-box">
        <strong className="tow-title">Which garage is right for it?</strong>
        <span>The customer sees the price and decides.</span>
        <${DropPicker}
          booking=${booking}
          faults=${faults}
          pickLabel="Suggest"
          busy=${busy}
          onPick=${(body) => send(() => api.put(`/api/tows/${booking.id}/destination`, body))}
          onClose=${changing ? () => setChanging(false) : undefined}
        />
        ${problem}
      </div>
    `;
  }
  return html`
    <div className="tow-box">
      <strong className="tow-title">${tow.name}</strong>
      ${tow.address && html`<span>${tow.address}</span>`}
      <div className="tow-total"><span>Towing, ${tow.km} km</span><strong>${money(tow.price)}</strong></div>
      <${YesList}
        items=${[
          { yes: tow.customerAgreed, done: "The customer agreed", waiting: "Waiting for the customer to agree" },
          tow.garage && { yes: tow.garageAgreed, done: "The garage can take it", waiting: "Waiting for the garage to confirm" },
        ].filter(Boolean)}
      />
      ${!tow.ready && contact}
      ${problem}
      <div className="btn-row">
        <${Button} type="button" size="sm" variant="outline" disabled=${busy} onClick=${() => setChanging(true)}>Change garage<//>
        <${Button} type="button" size="sm" icon="truck" disabled=${!tow.ready} loading=${busy} onClick=${() => send(() => api.patch(`/api/tows/${booking.id}/load`))}>It's on the truck<//>
      </div>
    </div>
  `;
}
