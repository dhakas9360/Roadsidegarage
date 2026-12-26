import { useState } from "react";
import html from "../../../lib/html.js";
import Layout, { Alert } from "../../../components/Layout.js";
import Button from "../../../components/Button.js";
import Icon from "../../../components/Icon.js";
import StatusBadge from "../../../components/StatusBadge.js";
import { SkeletonList, EmptyState } from "../../../components/Spinner.js";
import { APP_NAME } from "../../../lib/brand.js";
import { api } from "../../../api.js";
import { navigate } from "../../../router.js";
import { VEHICLE_EMOJI, humanize, money } from "../../../lib/format.js";
import { searchPlaces } from "./useGetHelp.js";

/** What to show instead of the page: still loading, couldn't load, or no vehicle yet. Null when it can be shown. */
export function notReady(help) {
  if (help.loading) return html`<${Layout} title=${APP_NAME}><${SkeletonList} count=${3} /><//>`;
  if (help.error) return html`<${Layout} title=${APP_NAME}><${Alert}>${help.error}<//><//>`;
  if (help.vehicles.length && help.vehicles.every(help.isBusy)) return allBusy(help);
  if (help.vehicles.length) return null;
  return html`
    <${Layout} title=${APP_NAME}>
      <div className="card">
        <${EmptyState} icon="car" title="Add your vehicle first" subtitle="Garages set their price by vehicle, so we need to know what you drive. It takes a minute.">
          <${Button} block=${false} icon="plus" onClick=${() => navigate("/customer/vehicles")}>Add a vehicle<//>
        <//>
      </div>
    <//>
  `;
}

/** Every vehicle already has help coming, and each can have one booking at a time: nothing to ask. */
function allBusy(help) {
  const one = help.vehicles.length === 1;
  return html`
    <${Layout} title=${APP_NAME}>
      <${ActiveBooking} booking=${help.activeBooking} />
      <div className="card">
        <${EmptyState}
          icon="wrench"
          title=${one ? `Your ${vehicleLabel(help.vehicles[0])} already has a booking` : "All your vehicles already have a booking"}
          subtitle="Track it, or cancel it if something changed. Then you can ask for help again."
        >
          <div className="btn-row">
            <${Button} block=${false} variant="outline" icon="plus" onClick=${() => navigate("/customer/vehicles")}>Add vehicle<//>
            <${Button} block=${false} onClick=${() => navigate("/customer/bookings")}>Track booking<//>
          </div>
        <//>
      </div>
    <//>
  `;
}

/** A booking in progress matters more than starting a new one, so it goes on top. */
export function ActiveBooking({ booking }) {
  if (!booking) return null;
  return html`
    <button type="button" className="gh-active" onClick=${() => navigate("/customer/bookings")}>
      <span className="gh-active-text">
        <strong>${booking.garage.name}</strong>
        <span>${humanize(booking.faultType.name)}. Tap to track it.</span>
      </span>
      <${StatusBadge} status=${booking.status} />
    </button>
  `;
}

export const vehicleLabel = (v) => v.model || humanize(v.vehicleType.name);
export const vehicleEmoji = (v) => VEHICLE_EMOJI[v.vehicleType.name] || "🚗";

const garageCount = (n) => `${n >= 100 ? "100+" : n} garage${n === 1 ? "" : "s"}`;

/** The one main button: how many garages can come, and from what price. */
export function SeeGarages({ help }) {
  const { matches, cheapest, canContinue } = help;
  if (help.vehicleBusy) return html`<${Button} type="button" size="lg" iconRight="chevron" onClick=${() => navigate("/customer/bookings")}>Track this vehicle's booking<//>`;
  let label = "See garages near you";
  if (matches.status === "loading" || matches.status === "idle") label = "Checking garages…";
  else if (matches.status === "ready" && !matches.garages.length) label = "No garage for this yet";
  else if (matches.status === "ready") label = `See ${garageCount(matches.garages.length)}${cheapest != null ? `, from ${money(cheapest)}` : ""}`;
  return html`<${Button} type="button" size="lg" disabled=${!canContinue} iconRight=${canContinue ? "chevron" : undefined} onClick=${() => help.seeGarages()}>${label}<//>`;
}

/** Why nothing can be booked for these answers, when that's the case. */
export function NoGarageNote({ help }) {
  const { matches, fault, vehicle } = help;
  if (help.vehicleBusy) {
    return html`<div className="alert alert-warning" role="status"><span className="alert-text">Your ${vehicleLabel(vehicle)} already has a booking. Track or cancel that one, or choose another vehicle.</span></div>`;
  }
  if (matches.status !== "ready" || matches.garages.length) return null;
  const job = `${humanize(fault.name).toLowerCase()} on a ${humanize(vehicle.vehicleType.name)}`;
  return html`
    <div className="alert alert-warning" role="status">
      <span className="alert-text">
        ${matches.nearbyTotal
          ? `${garageCount(matches.nearbyTotal)} nearby, but none ${matches.nearbyTotal === 1 ? "has" : "have"} a price for ${job} yet. Try another problem or vehicle.`
          : `No garage within ${matches.radiusKm} km of here yet. Check that the place is right.`}
      </span>
    </div>
  `;
}

/** Where are you: GPS in one tap, or type an address and pick the right match. */
export function PlacePicker({ help }) {
  const [text, setText] = useState("");
  const [found, setFound] = useState(null);
  const [searching, setSearching] = useState(false);
  const [problem, setProblem] = useState(null);

  const search = async () => {
    if (!text.trim()) return setProblem("Type an area, road or landmark first.");
    setSearching(true);
    setProblem(null);
    setFound(null);
    try {
      const list = await searchPlaces(text.trim());
      setFound(list);
      if (!list.length) setProblem("We couldn't find that place. Try a nearby town or landmark.");
    } catch {
      setProblem("Address search isn't working right now. Use your current location instead.");
    } finally {
      setSearching(false);
    }
    return undefined;
  };

  const pick = (p) => help.choosePlace({ lat: Number(p.lat.toFixed(5)), lng: Number(p.lng.toFixed(5)), name: p.name });

  return html`
    <div className="gh-place-picker">
      <${Button} type="button" icon="crosshair" loading=${help.locating} onClick=${() => help.locate()}>Use my current location<//>
      ${help.placeError && html`<p className="gh-problem" role="alert">${help.placeError}</p>`}
      ${help.lastPlace?.name &&
      html`
        <button type="button" className="gh-row" onClick=${() => pick(help.lastPlace)}>
          <span className="gh-row-icon"><${Icon} name="clock" size=${20} /></span>
          <span className="gh-row-text"><strong>Same place as last time</strong><span>${help.lastPlace.name}</span></span>
        </button>
      `}
      <label htmlFor="gh-address" className="gh-or">Or type where you are</label>
      <div className="input-row">
        <input
          id="gh-address"
          className="input"
          placeholder="Area, road or landmark"
          value=${text}
          onChange=${(e) => setText(e.target.value)}
          onKeyDown=${(e) => {
            if (e.key !== "Enter") return;
            e.preventDefault();
            search();
          }}
        />
        <${Button} type="button" variant="outline" size="sm" icon="search" loading=${searching} onClick=${search}>Search<//>
      </div>
      ${problem && html`<p className="gh-problem" role="alert">${problem}</p>`}
      ${found?.map(
        (p, i) => html`
          <button type="button" key=${i} className="gh-row" onClick=${() => pick(p)}>
            <span className="gh-row-icon"><${Icon} name="pin" size=${20} /></span>
            <span className="gh-row-text"><strong>${p.name}</strong><span>${p.detail}</span></span>
          </button>
        `
      )}
    </div>
  `;
}

/** "Not sure": describe it in your own words, then confirm the guess. Nothing is picked without a yes. */
export function DescribeIt({ faults, onAnswer, onClose }) {
  const [text, setText] = useState("");
  const [busy, setBusy] = useState(false);
  const [problem, setProblem] = useState(null);
  const [guess, setGuess] = useState(null);

  const ask = async () => {
    if (!text.trim()) return setProblem("Write a few words about what you see or hear.");
    setBusy(true);
    setProblem(null);
    setGuess(null);
    try {
      setGuess(await api.post("/api/ai/classify-fault", { description: text.trim() }));
    } catch (err) {
      setProblem(`${err.message} You can also pick the closest problem from the list.`);
    } finally {
      setBusy(false);
    }
    return undefined;
  };

  const known = guess && faults.some((f) => f.id === guess.faultTypeId);

  return html`
    <div className="gh-describe fade-in">
      <label htmlFor="gh-describe">What do you see, hear or smell?</label>
      <textarea id="gh-describe" className="input" rows="2" maxLength="500" autoFocus placeholder="e.g. grinding noise when I brake" value=${text} onChange=${(e) => setText(e.target.value)}></textarea>
      ${problem && html`<p className="gh-problem" role="alert">${problem}</p>`}
      ${known
        ? html`
            <div className="gh-guess" role="status">
              <strong>Sounds like: ${humanize(guess.faultTypeName)}</strong>
              <span>${guess.explanation}</span>
            </div>
            <div className="btn-row">
              <${Button} type="button" variant="outline" onClick=${onClose}>Pick myself<//>
              <${Button} type="button" icon="check" onClick=${() => onAnswer(guess.faultTypeId)}>That's it<//>
            </div>
          `
        : html`
            <div className="btn-row">
              <${Button} type="button" variant="outline" onClick=${onClose}>Back to list<//>
              <${Button} type="button" icon="sparkles" loading=${busy} onClick=${ask}>Find the problem<//>
            </div>
          `}
    </div>
  `;
}
