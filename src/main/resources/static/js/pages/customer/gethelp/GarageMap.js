import { useEffect, useRef } from "react";
import html from "../../../lib/html.js";
import { money } from "../../../lib/format.js";

const SHOWN = 6; // the map frames the nearest few; the rest are there when zooming out
const animate = () => !window.matchMedia("(prefers-reduced-motion: reduce)").matches;

/** You (a dot that can be dragged) and the garages around you, each pin showing its price for this job. */
export default function GarageMap({ place, garages, openId, onOpen, onMove }) {
  const box = useRef(null);
  const map = useRef(null);
  const you = useRef(null);
  const pins = useRef(new Map()); // garage id -> marker
  const move = useRef(onMove);
  move.current = onMove;

  useEffect(() => {
    const L = window.L;
    if (!box.current) return undefined;
    const m = L.map(box.current, { zoomControl: false, scrollWheelZoom: false }).setView([place.lat, place.lng], 13);
    L.tileLayer("https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png", { maxZoom: 19, attribution: "© OpenStreetMap" }).addTo(m);
    L.control.zoom({ position: "topright" }).addTo(m);
    m.on("click", () => onOpen(null));

    const icon = L.divIcon({ className: "", html: '<div class="gh-you"><span></span></div>', iconSize: [44, 44], iconAnchor: [22, 22] });
    const dot = L.marker([place.lat, place.lng], { icon, draggable: true, autoPan: true, title: "You. Drag to move.", zIndexOffset: 1000 }).addTo(m);
    dot.on("dragend", () => {
      const { lat, lng } = dot.getLatLng();
      move.current(Number(lat.toFixed(5)), Number(lng.toFixed(5)));
    });
    map.current = m;
    you.current = dot;

    return () => {
      map.current = null;
      pins.current.clear();
      try {
        m.stop().remove();
      } catch (err) {
        console.warn("Map cleanup failed", err); // thrown here it would blank the whole page
      }
    };
  }, []);

  useEffect(() => {
    if (map.current) you.current.setLatLng([place.lat, place.lng]);
  }, [place.lat, place.lng]);

  useEffect(() => {
    if (!map.current) return;
    pins.current.forEach((pin) => pin.remove());
    pins.current = new Map(
      garages.map((g) => {
        const icon = window.L.divIcon({ className: "", html: `<div class="gh-price">${money(g.price)}</div>`, iconSize: [0, 0] });
        const pin = window.L.marker([g.garage.latitude, g.garage.longitude], { icon, title: g.garage.name, alt: `${g.garage.name}, ${money(g.price)}` });
        return [g.garage.id, pin.on("click", () => onOpen(g.garage.id)).addTo(map.current)];
      })
    );
  }, [garages]);

  // the open garage: a darker pin, moved clear of the card that covers the bottom of the map
  useEffect(() => {
    if (!map.current) return;
    pins.current.forEach((pin, id) => pin.getElement()?.firstChild.classList.toggle("open", id === openId));
    const pin = pins.current.get(openId);
    if (pin) map.current.panInside(pin.getLatLng(), { paddingTopLeft: [50, 60], paddingBottomRight: [50, 130], animate: animate() });
  }, [openId, garages]);

  // show you and the nearest garages together
  const nearest = garages.slice(0, SHOWN);
  const frame = [place.lat, place.lng, ...nearest.map((g) => g.garage.id)].join();
  useEffect(() => {
    if (!map.current || !nearest.length) return;
    map.current.fitBounds([[place.lat, place.lng], ...nearest.map((g) => [g.garage.latitude, g.garage.longitude])], {
      paddingTopLeft: [44, 56],
      paddingBottomRight: [44, 34],
      maxZoom: 15,
      animate: animate(),
    });
  }, [frame]);

  return html`<div ref=${box} className="gh-map-box" role="application" aria-label="Map of you and nearby garages"></div>`;
}
