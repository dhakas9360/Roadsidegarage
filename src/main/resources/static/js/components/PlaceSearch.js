import { useState } from "react";
import html from "../lib/html.js";
import Button from "./Button.js";
import Icon from "./Icon.js";
import { searchPlaces } from "../lib/places.js";

/** Type an address, then pick the right match: onPick({ lat, lng, name, detail }). */
export default function PlaceSearch({ id, label, onPick, failHint = "" }) {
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
      setProblem(`Address search isn't working right now. ${failHint || "Try again in a minute."}`);
    } finally {
      setSearching(false);
    }
    return undefined;
  };

  return html`
    <label htmlFor=${id} className="gh-or">${label}</label>
    <div className="input-row">
      <input
        id=${id}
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
        <button type="button" key=${i} className="gh-row" onClick=${() => onPick(p)}>
          <span className="gh-row-icon"><${Icon} name="pin" size=${20} /></span>
          <span className="gh-row-text"><strong>${p.name}</strong><span>${p.detail}</span></span>
        </button>
      `
    )}
  `;
}
