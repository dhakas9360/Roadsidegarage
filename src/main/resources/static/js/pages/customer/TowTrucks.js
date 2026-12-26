import { useEffect, useState } from "react";
import html from "../../lib/html.js";
import Layout, { Alert } from "../../components/Layout.js";
import Button from "../../components/Button.js";
import Icon from "../../components/Icon.js";
import { RatingStars } from "../../components/RatingStars.js";
import { SkeletonList, EmptyState } from "../../components/Spinner.js";
import { api } from "../../api.js";
import { useRoute, navigate } from "../../router.js";
import { localDate, money, towRate } from "../../lib/format.js";
import { addressHint, forgetAnswers } from "./gethelp/useGetHelp.js";

/** Tow trucks for this vehicle: the ones that can come now first. With a known destination each shows its total. */
export default function TowTrucks() {
  const { params } = useRoute();
  const [trucks, setTrucks] = useState(null);
  const [error, setError] = useState(null);
  const [address, setAddress] = useState(() => params.get("address") || addressHint(params.get("lat"), params.get("lng")));
  const [addressTouched, setAddressTouched] = useState(false);
  const [bookingId, setBookingId] = useState(null);

  const drop = params.get("dropName") && {
    name: params.get("dropName"),
    address: params.get("dropAddress") || null,
    latitude: Number(params.get("dropLat")),
    longitude: Number(params.get("dropLng")),
  };

  useEffect(() => {
    const query = new URLSearchParams({ lat: params.get("lat"), lng: params.get("lng"), radiusKm: params.get("radiusKm"), vehicleTypeId: params.get("vehicleTypeId") });
    if (drop) {
      query.set("dropLat", drop.latitude);
      query.set("dropLng", drop.longitude);
    }
    api
      .get(`/api/tows/nearby?${query}`)
      .then(setTrucks)
      .catch((err) => setError(err.message));
  }, []);

  const addressMissing = !address.trim();

  const book = async (garageId) => {
    if (addressMissing) {
      setAddressTouched(true);
      setError("Add where the vehicle is, then tap Get this truck.");
      document.getElementById("tow-address")?.focus();
      return;
    }
    setError(null);
    setBookingId(garageId);
    try {
      await api.post("/api/tows", {
        garageId,
        vehicleId: Number(params.get("vehicleId")),
        faultTypeId: params.get("faultTypeId") ? Number(params.get("faultTypeId")) : null,
        appointmentDate: localDate(0), // a tow truck comes right away
        serviceAddress: address.trim(),
        serviceLatitude: Number(params.get("lat")),
        serviceLongitude: Number(params.get("lng")),
        destination: drop || null,
      });
      forgetAnswers();
      navigate("/customer/bookings");
    } catch (err) {
      setError(err.message);
      window.scrollTo({ top: 0, behavior: "smooth" });
    } finally {
      setBookingId(null);
    }
  };

  return html`
    <${Layout} title="Tow trucks" subtitle=${drop ? `To ${drop.name}` : "The driver suggests a garage"} back="/customer/home?step=drop">
      <${Alert} onClose=${() => setError(null)}>${error}<//>

      <div className="card">
        <div className="field">
          <label htmlFor="tow-address">Where is the vehicle?</label>
          <input
            id="tow-address"
            required
            maxLength="255"
            placeholder="e.g. Jaipur Road, near the toll plaza"
            value=${address}
            aria-invalid=${addressTouched && addressMissing}
            style=${addressTouched && addressMissing ? { borderColor: "var(--red)" } : undefined}
            onBlur=${() => setAddressTouched(true)}
            onChange=${(e) => setAddress(e.target.value)}
          />
          <p className="hint">Add a landmark so the driver finds you faster.</p>
        </div>
      </div>

      ${!trucks && !error && html`<${SkeletonList} count=${2} />`}
      ${trucks?.length === 0 &&
      html`
        <div className="card">
          <${EmptyState} icon="truck" title="No tow truck near here yet" subtitle="No garage around you tows this type of vehicle right now. Check that the place is right.">
            <${Button} block=${false} variant="outline" icon="back" onClick=${() => navigate("/customer/home?step=place")}>Change place<//>
          <//>
        </div>
      `}

      ${trucks?.map(
        (t) => html`
          <div key=${t.garage.id} className="card fade-in">
            <div className="card-row top">
              <div style=${{ minWidth: 0 }}>
                <p className="card-title">${t.garage.name}</p>
                <p className="card-sub">${t.garage.address}</p>
              </div>
              <div style=${{ textAlign: "right", flexShrink: 0 }}>
                ${t.price != null ? html`<div className="price">${money(t.price)}</div><span className="muted" style=${{ fontSize: 13 }}>for ${t.km} km</span>` : html`<span className="muted" style=${{ fontSize: 13 }}>from</span><div className="price">${money(t.basePrice)}</div>`}
              </div>
            </div>
            <div className="meta-list">
              <span className="meta"><${Icon} name="tag" size=${15} /> ${towRate(t)}</span>
              <span className="meta"><${Icon} name="navigate" size=${15} /> ${t.distanceKm.toFixed(1)} km away from you</span>
              <span className="meta"><${Icon} name="clock" size=${15} /> ${t.driverFree ? "A driver is free now" : "All drivers are busy. You'd get the next free one."}</span>
              <span className="meta"><${RatingStars} value=${t.garage.rating} count=${t.garage.ratingCount || 0} /></span>
            </div>
            <div className="card-footer">
              <span className="muted">Pay after the drop-off</span>
              <${Button} size="sm" iconRight="chevron" loading=${bookingId === t.garage.id} disabled=${bookingId !== null && bookingId !== t.garage.id} onClick=${() => book(t.garage.id)}>Get this truck<//>
            </div>
          </div>
        `
      )}
      ${trucks?.length > 0 && html`<p className="hint" style=${{ textAlign: "center" }}>Distances by road are estimated from the map. The price doesn't change once you agree to it.</p>`}
    <//>
  `;
}
