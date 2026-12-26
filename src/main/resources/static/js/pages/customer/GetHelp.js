import { useEffect, useRef, useState } from "react";
import html from "../../lib/html.js";
import Layout from "../../components/Layout.js";
import Button from "../../components/Button.js";
import Icon from "../../components/Icon.js";
import { RatingStars } from "../../components/RatingStars.js";
import { APP_NAME } from "../../lib/brand.js";
import { useAuth } from "../../auth.js";
import { navigate, useRoute } from "../../router.js";
import { FAULT_EMOJI, humanize, mapsLink, money } from "../../lib/format.js";
import useGetHelp from "./gethelp/useGetHelp.js";
import GarageMap from "./gethelp/GarageMap.js";
import Milestones from "./gethelp/Milestones.js";
import PlaceSearch from "../../components/PlaceSearch.js";
import { ActiveBooking, DescribeIt, NextForTowing, NoGarageNote, PlacePicker, SeeGarages, notReady, vehicleEmoji, vehicleLabel } from "./gethelp/parts.js";

const HOME = "/customer/home";
const NO_PINS = []; // the tow truck comes to you, so the map only has to show where you are
const pathOf = (key) => (key === "problem" ? HOME : `${HOME}?step=${key}`);

export default function GetHelp() {
  const { session } = useAuth();
  const help = useGetHelp(session?.userId);
  return notReady(help) || html`<${Steps} help=${help} />`;
}

/**
 * One question per screen: problem, vehicle, place (with the garages on a map). Each step has its own
 * address, so the phone's back button goes one question back. The vehicle question is skipped when
 * there's only one vehicle. Towing asks one more: where to take it.
 */
function Steps({ help }) {
  const { params } = useRoute();
  const { fault, towing, vehicle, vehicles, place } = help;
  const heading = useRef(null);

  const steps = [
    { key: "problem", label: "Problem", answer: towing ? "Towing" : fault && humanize(fault.name) },
    vehicles.length > 1 && { key: "vehicle", label: "Vehicle", answer: vehicle && vehicleLabel(vehicle) },
    { key: "place", label: "Place", answer: place?.name },
    towing && { key: "drop", label: "Take it to" },
  ].filter(Boolean);
  const asked = steps.findIndex((s) => s.key === params.get("step"));
  const answered = fault || towing;
  // the last question of a tow needs a place first
  const at = !answered || asked < 0 ? 0 : steps[asked].key === "drop" && !(place && vehicle) ? asked - 1 : asked;
  const step = steps[at].key;
  const next = () => navigate(pathOf(steps[at + 1].key));

  // a new question: start at its top, and tell screen readers what it is
  const shown = useRef(step);
  useEffect(() => {
    if (shown.current === step) return;
    shown.current = step;
    window.scrollTo(0, 0);
    heading.current?.focus({ preventScroll: true });
  }, [step]);

  const Question = { problem: ProblemStep, vehicle: VehicleStep, place: PlaceStep, drop: DropStep }[step];
  return html`
    <${Layout} title=${APP_NAME} back=${at > 0 ? pathOf(steps[at - 1].key) : undefined}>
      <${Milestones} steps=${steps} at=${at} onGo=${(key) => navigate(pathOf(key))} />
      ${step === "problem" && html`<${ActiveBooking} booking=${help.activeBooking} />`}
      <div key=${step} className="gh-step"><${Question} help=${help} heading=${heading} onNext=${next} /></div>
    <//>
  `;
}

function ProblemStep({ help, heading, onNext }) {
  const [describing, setDescribing] = useState(false);
  const answer = (faultId) => {
    help.pickFault(faultId);
    onNext();
  };
  const tow = () => {
    help.pickTowing();
    onNext();
  };
  return html`
    <h2 ref=${heading} tabIndex="-1" className="gh-question">What's wrong?</h2>
    ${describing
      ? html`<${DescribeIt} faults=${help.faults} onClose=${() => setDescribing(false)} onAnswer=${answer} />`
      : html`
          <div className="gh-options">
            ${help.faults.filter((f) => !f.workshopOnly).map(
              (f) => html`
                <${Option}
                  key=${f.id}
                  emoji=${FAULT_EMOJI[f.name] || "🔧"}
                  title=${humanize(f.name)}
                  detail=${f.description}
                  chosen=${!help.towing && f.id === help.fault?.id}
                  onClick=${() => answer(f.id)}
                />
              `
            )}
            <${Option} icon="truck" title="It needs towing" detail="It can't be driven, or was in an accident" chosen=${help.towing} onClick=${tow} />
            <${Option} emoji="🤔" title="I'm not sure" detail="Describe it and we'll work it out" onClick=${() => setDescribing(true)} />
          </div>
        `}
  `;
}

function VehicleStep({ help, heading, onNext }) {
  return html`
    <h2 ref=${heading} tabIndex="-1" className="gh-question">Which vehicle?</h2>
    <div className="gh-options">
      ${help.vehicles.map(
        (v) => html`
          <${Option}
            key=${v.id}
            emoji=${vehicleEmoji(v)}
            title=${vehicleLabel(v)}
            detail=${help.isBusy(v) ? "Already has a booking" : v.licensePlate || humanize(v.vehicleType.name)}
            chosen=${v.id === help.vehicle?.id}
            onClick=${() => {
              help.pickVehicle(v.id);
              onNext();
            }}
          />
        `
      )}
      <${Option} icon="plus" title="Add another vehicle" onClick=${() => navigate("/customer/vehicles")} />
    </div>
  `;
}

/** Where you are, then the garages around you with their prices: book one, or drive there yourself. */
function PlaceStep({ help, heading, onNext }) {
  const { place, matches } = help;
  const [openId, setOpenId] = useState(null);
  const hasMap = Boolean(window.L); // no map when its files couldn't be downloaded
  const open = !help.vehicleBusy && matches.garages.find((g) => g.garage.id === openId);

  if (!place) {
    return html`
      <h2 ref=${heading} tabIndex="-1" className="gh-question">Where are you?</h2>
      <${PlacePicker} help=${help} />
    `;
  }
  return html`
    <h2 ref=${heading} tabIndex="-1" className="gh-question">Is this the right place?</h2>
    <div className="gh-here">
      <span className="gh-here-pin"><${Icon} name="pin" size=${24} /></span>
      <span className="gh-row-text">
        <strong>${place.name || "Finding the name of this place…"}</strong>
        <span>${hasMap ? "Not right? Drag the blue dot." : "The map couldn't load. Not right? Tap Change."}</span>
      </span>
      <button type="button" className="gh-change" onClick=${help.clearPlace}>Change</button>
    </div>

    ${hasMap &&
    html`
      <div className="gh-map">
        <${GarageMap} place=${place} garages=${help.towing ? NO_PINS : matches.garages} openId=${open ? openId : null} onOpen=${setOpenId} onMove=${(lat, lng) => help.choosePlace({ lat, lng, name: null })} />
        ${open &&
        html`
          <div className="gh-garage fade-in" role="status">
            <span className="gh-row-text">
              <strong>${open.garage.name}</strong>
              <span>${open.distanceKm.toFixed(1)} km away, ${open.garage.address}</span>
              <${RatingStars} value=${open.garage.rating} count=${open.garage.ratingCount || 0} />
            </span>
            <button type="button" className="icon-btn" aria-label="Close garage" onClick=${() => setOpenId(null)}><${Icon} name="x" size=${18} /></button>
          </div>
        `}
      </div>
    `}

    <${NoGarageNote} help=${help} />
    ${hasMap && !open && !help.towing && help.canContinue && matches.garages.length > 0 && html`<p className="gh-tip">Tap a price to see that garage and get directions.</p>`}
    <div className="gh-next">
      ${help.towing
        ? html`<${NextForTowing} help=${help} onNext=${onNext} />`
        : open
        ? html`
            <a className="btn btn-outline btn-lg" href=${mapsLink(open.garage.latitude, open.garage.longitude)} target="_blank" rel="noopener"><${Icon} name="navigate" size=${18} /><span>Directions</span></a>
            <${Button} type="button" size="lg" disabled=${!help.canContinue} onClick=${() => help.seeGarages(open.garage.id)}>Book, ${money(open.price)}<//>
          `
        : html`<${SeeGarages} help=${help} />`}
    </div>
  `;
}

/** The last question for towing. "Not sure" comes first: the driver, who sees the vehicle, knows best. */
function DropStep({ help, heading }) {
  const [known, setKnown] = useState(false);
  return html`
    <h2 ref=${heading} tabIndex="-1" className="gh-question">Where should it go?</h2>
    <div className="gh-options">
      <${Option} icon="users" title="Not sure, let the driver suggest" detail="They look at it and know the right garage. You see the price and decide." onClick=${() => help.seeTowTrucks(null)} />
      <${Option} icon="pin" title="I know where" detail="Home, or a garage you trust" chosen=${known} onClick=${() => setKnown(true)} />
    </div>
    ${known && html`<div className="fade-in"><${PlaceSearch} id="gh-drop" label="Search, then tap the right match" onPick=${help.seeTowTrucks} /></div>`}
  `;
}

function Option({ emoji, icon, title, detail, chosen, onClick }) {
  return html`
    <button type="button" className=${`gh-option ${chosen ? "chosen" : ""}`} onClick=${onClick}>
      <span className="gh-option-pic">${emoji || html`<${Icon} name=${icon} size=${22} />`}</span>
      <span className="gh-row-text"><strong>${title}</strong>${detail && html`<span>${detail}</span>`}</span>
      <${Icon} name=${chosen ? "check" : "chevron"} size=${20} />
    </button>
  `;
}
