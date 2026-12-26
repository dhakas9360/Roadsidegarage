import { useEffect, useState } from "react";
import html from "../../lib/html.js";
import Button, { ConfirmButton } from "../../components/Button.js";
import Icon from "../../components/Icon.js";
import { Alert } from "../../components/Layout.js";
import { api } from "../../api.js";
import { humanize, money } from "../../lib/format.js";
import { useLive } from "../../live.js";

/** Vehicles another garage's tow truck is bringing here. While one waits for an answer, a customer waits at the roadside. */
export default function IncomingTows({ garageId }) {
  const [tows, setTows] = useState([]);
  const [busyId, setBusyId] = useState(null);
  const [error, setError] = useState(null);

  const load = () => api.get(`/api/tows/incoming?garageId=${garageId}`).then(setTows).catch((err) => setError(err.message));
  useEffect(() => {
    load();
  }, [garageId]);
  // a notification also says when a vehicle goes somewhere else after all
  useLive(["booking", "notification"], (data, type) => {
    if (type !== "booking" || String(data?.garageId) === String(garageId)) load();
  });

  const answer = async (t, accept) => {
    setBusyId(t.bookingId);
    setError(null);
    try {
      await api.patch(`/api/tows/${t.bookingId}/garage-answer?proposal=${t.proposal}&accept=${accept}`);
    } catch (err) {
      setError(err.message);
    }
    await load();
    setBusyId(null);
  };

  return html`
    <${Alert} onClose=${() => setError(null)}>${error}<//>
    ${tows.map(
      (t) => html`
        <article key=${t.bookingId} className=${`card fade-in ${t.garageAgreed ? "" : "tow-ask"}`}>
          <p className="card-title">${t.garageAgreed ? (t.onTheTruck ? "On the way to you" : "Coming to you") : "Can you take this vehicle?"}</p>
          <p className="card-sub">${t.vehicleModel || humanize(t.vehicleType)}${t.vehicleModel ? `, ${humanize(t.vehicleType)}` : ""}${t.licensePlate ? ` · ${t.licensePlate}` : ""}</p>
          <div className="meta-list">
            <span className="meta"><${Icon} name="wrench" size=${15} /> ${t.faultType ? humanize(t.faultType) : "The problem isn't known yet"}</span>
            <span className="meta"><${Icon} name="tag" size=${15} /> ${t.repairPrice != null ? `Your listed price: ${money(t.repairPrice)}` : "You have no listed price for this. Agree one with the customer."}</span>
            <span className="meta"><${Icon} name="truck" size=${15} /> ${t.towedBy}, ${t.km} km by road</span>
            ${t.driverName &&
            html`
              <span className="meta">
                <${Icon} name="user" size=${15} /><span>${t.driverName}, the driver</span>
                ${t.driverPhone && html`<span className="meta-sep">·</span><a href=${`tel:${t.driverPhone}`}>${t.driverPhone}</a>`}
              </span>
            `}
          </div>
          ${t.garageAgreed && !t.onTheTruck && html`<p className="hint">${t.customerAgreed ? "The driver is loading it." : "Waiting for the customer to agree."}</p>`}
          ${!t.onTheTruck &&
          html`
            <div className="btn-row" style=${{ marginTop: 14 }}>
              <${ConfirmButton} size="sm" variant="outline" confirmLabel="Tap again to refuse" disabled=${busyId !== null} onConfirm=${() => answer(t, false)}>Can't take it<//>
              ${!t.garageAgreed && html`<${Button} size="sm" icon="check" loading=${busyId === t.bookingId} disabled=${busyId !== null} onClick=${() => answer(t, true)}>Yes, bring it<//>`}
            </div>
          `}
        </article>
      `
    )}
  `;
}
