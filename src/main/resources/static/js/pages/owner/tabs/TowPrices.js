import { useEffect, useState } from "react";
import html from "../../../lib/html.js";
import Button from "../../../components/Button.js";
import Icon from "../../../components/Icon.js";
import { Alert } from "../../../components/Layout.js";
import { api } from "../../../api.js";
import { VEHICLE_EMOJI, humanize, money, towRate } from "../../../lib/format.js";

const EXAMPLE_KM = 12;
const EMPTY = { basePrice: "", includedKm: "", perKm: "" };

/** What this garage charges to tow each type of vehicle. No price means it doesn't tow those. */
export default function TowPrices({ garageId, vehicleTypes, onChange }) {
  const [rates, setRates] = useState([]);
  const [open, setOpen] = useState(null); // vehicle type id being edited
  const [form, setForm] = useState(EMPTY);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState(null);

  const load = () => api.get(`/api/garages/${garageId}/tow-prices`).then(setRates).catch((err) => setError(err.message));
  useEffect(() => {
    load();
  }, [garageId]);

  const rateOf = (typeId) => rates.find((r) => r.vehicleType.id === typeId);
  const edit = (typeId) => {
    // start from the last rate set: most vehicles cost about the same to tow
    const from = rateOf(typeId) || rates[rates.length - 1];
    setForm(from ? { basePrice: String(from.basePrice), includedKm: String(from.includedKm), perKm: String(from.perKm) } : EMPTY);
    setError(null);
    setOpen(open === typeId ? null : typeId);
  };
  const run = async (call) => {
    setBusy(true);
    setError(null);
    try {
      await call();
      setOpen(null);
      await load();
      onChange?.();
    } catch (err) {
      setError(err.message);
    } finally {
      setBusy(false);
    }
  };
  const save = (e) => {
    e.preventDefault();
    run(() => api.put(`/api/garages/${garageId}/tow-prices`, { vehicleTypeId: open, basePrice: Number(form.basePrice), includedKm: Number(form.includedKm), perKm: Number(form.perKm) }));
  };

  const field = (key, label, placeholder, min) => html`
    <div className="field">
      <label htmlFor=${`tow-${key}`}>${label}</label>
      <input id=${`tow-${key}`} required type="number" min=${min} step="1" inputMode="numeric" placeholder=${placeholder} value=${form[key]} onChange=${(e) => setForm({ ...form, [key]: e.target.value })} />
    </div>
  `;
  const complete = form.basePrice !== "" && form.includedKm !== "" && form.perKm !== "";
  const example = complete && Number(form.basePrice) + Number(form.perKm) * Math.max(0, EXAMPLE_KM - Number(form.includedKm));

  return html`
    <div className="section-title">Towing</div>
    <p className="hint" style=${{ margin: "-4px 2px 10px" }}>Do you have a tow truck? Set a price for each vehicle it can carry.</p>
    <${Alert} onClose=${() => setError(null)}>${error}<//>
    <div className="price-table">
      ${vehicleTypes.map((v) => {
        const rate = rateOf(v.id);
        return html`
          <div key=${v.id}>
            <button type="button" className="price-row tow-rate" aria-expanded=${open === v.id} onClick=${() => edit(v.id)}>
              <span>${VEHICLE_EMOJI[v.name] || "🚗"} ${humanize(v.name)}</span>
              <span className=${rate ? "" : "muted"}>${rate ? towRate(rate) : "Not towed"}</span>
              <${Icon} name=${rate ? "edit" : "plus"} size=${15} />
            </button>
            ${open === v.id &&
            html`
              <form className="tow-rate-form fade-in" onSubmit=${save}>
                <div className="tow-rate-fields">
                  ${field("basePrice", "Price (₹)", "e.g. 800", 1)} ${field("includedKm", "Covers (km)", "e.g. 5", 0)} ${field("perKm", "Then ₹ per km", "e.g. 25", 0)}
                </div>
                ${complete && html`<p className="hint">A ${EXAMPLE_KM} km tow would cost ${money(example)}. Counted from the vehicle to where you drop it.</p>`}
                <div className="btn-row" style=${{ marginTop: 10 }}>
                  ${rate && html`<${Button} type="button" size="sm" variant="outline" disabled=${busy} onClick=${() => run(() => api.del(`/api/garages/${garageId}/tow-prices/${v.id}`))}>Stop towing these<//>`}
                  <${Button} type="submit" size="sm" loading=${busy}>Save<//>
                </div>
              </form>
            `}
          </div>
        `;
      })}
    </div>
  `;
}
