import { useState } from "react";
import html from "../../lib/html.js";
import Button from "../../components/Button.js";
import { RatingStars } from "../../components/RatingStars.js";
import DropPicker from "../../components/tow/DropPicker.js";
import YesList from "../../components/tow/YesList.js";
import { api } from "../../api.js";
import { humanize, money, towRate } from "../../lib/format.js";

/** Where the towed vehicle goes: the driver suggests, the customer decides, and nothing moves before that. */
export default function TowPanel({ booking, onChange }) {
  const { tow } = booking;
  const [choosing, setChoosing] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState(null);

  // reload after a refusal too: it usually means the destination just changed
  const send = async (call) => {
    setBusy(true);
    setError(null);
    try {
      await call();
      setChoosing(false);
    } catch (err) {
      setError(err.message);
    }
    await onChange();
    setBusy(false);
  };
  const choose = (body) => send(() => api.put(`/api/tows/${booking.id}/destination`, body));
  const agree = () => send(() => api.patch(`/api/tows/${booking.id}/agree?proposal=${tow.proposal}`));

  const problem = error && html`<p className="gh-problem" role="alert">${error}</p>`;

  if (tow.loadedAt) {
    return html`<div className="tow-box"><strong className="tow-title">On the way to ${tow.name}</strong><span>Towing ${money(tow.price)}. ${repairLine(booking)}</span></div>`;
  }
  if (choosing) {
    return html`
      <div className="tow-box">
        <strong className="tow-title">Where should it go?</strong>
        <${DropPicker} booking=${booking} pickLabel="Go here" busy=${busy} onPick=${choose} onClose=${() => setChoosing(false)} />
        ${problem}
      </div>
    `;
  }
  if (!tow.name) {
    return html`
      <div className="tow-box">
        <strong className="tow-title">${booking.status === "IN_PROGRESS" ? "Your driver is choosing a garage" : "The driver suggests a garage"}</strong>
        <span>You see the garage and the total price first. Your vehicle only moves when you agree.</span>
        <span className="muted">${towRate(tow)}</span>
        ${problem}
        <${Button} type="button" size="sm" variant="outline" onClick=${() => setChoosing(true)}>Choose it myself<//>
      </div>
    `;
  }
  return html`
    <div className=${`tow-box ${tow.customerAgreed ? "" : "ask"}`}>
      ${!tow.customerAgreed && html`<span className="tow-from">Your driver suggests</span>`}
      <strong className="tow-title">${tow.customerAgreed ? `Going to ${tow.name}` : tow.name}</strong>
      ${tow.garage ? html`<${RatingStars} value=${tow.garage.rating} count=${tow.garage.ratingCount || 0} />` : null}
      ${tow.address && html`<span>${tow.address}</span>`}
      <div className="tow-total"><span>Towing, ${tow.km} km</span><strong>${money(tow.price)}</strong></div>
      <span className="muted">${repairLine(booking)}</span>
      ${tow.garage &&
      html`<${YesList}
        items=${[
          tow.customerAgreed && { yes: true, done: "You agreed" },
          { yes: tow.garageAgreed, done: "The garage can take it", waiting: "Waiting for the garage to confirm" },
        ].filter(Boolean)}
      />`}
      ${problem}
      <div className="btn-row">
        <${Button} type="button" size=${tow.customerAgreed ? "sm" : "md"} variant="outline" disabled=${busy} onClick=${() => setChoosing(true)}>${tow.customerAgreed ? "Change garage" : "Choose another"}<//>
        ${!tow.customerAgreed && html`<${Button} type="button" loading=${busy} onClick=${agree}>Agree, ${money(tow.price)}<//>`}
      </div>
    </div>
  `;
}

/** What happens after the drop-off, and what that costs. */
function repairLine({ tow, faultType }) {
  if (!tow.garage) return "The repair there isn't booked through Mechloo.";
  if (tow.repairPrice == null) return "The garage tells you the repair price after looking at it. You pay that separately.";
  return `${humanize(faultType?.name)} there: ${faultType?.workshopOnly ? "from " : ""}${money(tow.repairPrice)}, paid separately.`;
}
