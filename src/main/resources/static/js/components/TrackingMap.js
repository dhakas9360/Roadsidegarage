import { useEffect, useRef, useState } from "react";
import html from "../lib/html.js";
import Icon from "./Icon.js";
import { api } from "../api.js";
import { useLive } from "../live.js";

function agoText(iso) {
  if (!iso) return "";
  const secs = Math.max(0, Math.round((Date.now() - new Date(iso).getTime()) / 1000));
  if (secs < 10) return "just now";
  if (secs < 60) return `${secs}s ago`;
  const mins = Math.round(secs / 60);
  return `${mins} min ago`;
}

function pinIcon(kind) {
  // CSS-drawn markers (Leaflet's default PNG icons need extra asset paths)
  return window.L.divIcon({
    className: "",
    html: `<div class="map-pin map-pin-${kind}"><span></span></div>`,
    iconSize: [28, 28],
    iconAnchor: [14, 14],
  });
}

/**
 * Live map + ETA for a booking whose technician is on the way or on site.
 * Loads /api/bookings/{id}/tracking, then follows "location" events from the live stream.
 */
export default function TrackingMap({ bookingId, status, compact }) {
  const [track, setTrack] = useState(null);
  const [error, setError] = useState(null);
  const [, setTick] = useState(0);
  const mapEl = useRef(null);
  const map = useRef(null);
  const techMarker = useRef(null);
  const homeMarker = useRef(null);
  const fitted = useRef(false);

  const load = () =>
    api
      .get(`/api/bookings/${bookingId}/tracking`)
      .then((t) => {
        setTrack(t);
        setError(null);
      })
      .catch((err) => setError(err.message));

  useEffect(() => {
    load();
  }, [bookingId, status]);

  // live position pushes; also refresh on (re)connect
  useLive(["location"], (data, type) => {
    if (type === "reconnected") return load();
    if (data?.bookingId !== Number(bookingId)) return;
    setTrack((t) =>
      t && {
        ...t,
        technicianLatitude: data.latitude,
        technicianLongitude: data.longitude,
        distanceKm: data.distanceKm,
        etaMinutes: data.etaMinutes,
        locationUpdatedAt: new Date().toISOString(),
        stale: false,
      }
    );
  });

  // keep "updated 20s ago" fresh
  useEffect(() => {
    const id = setInterval(() => setTick((n) => n + 1), 10000);
    return () => clearInterval(id);
  }, []);

  // create the map once the container exists
  useEffect(() => {
    if (!window.L || !mapEl.current || map.current) return;
    map.current = window.L.map(mapEl.current, { zoomControl: !compact, attributionControl: true, scrollWheelZoom: false });
    window.L.tileLayer("https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png", {
      maxZoom: 19,
      attribution: "© OpenStreetMap",
    }).addTo(map.current);
    return () => {
      map.current?.remove();
      map.current = null;
      techMarker.current = null;
      homeMarker.current = null;
      fitted.current = false;
    };
  }, [track !== null]);

  // place / move markers
  useEffect(() => {
    if (!map.current || !track) return;
    const L = window.L;
    const home = track.serviceLatitude != null ? [track.serviceLatitude, track.serviceLongitude] : null;
    const tech = track.technicianLatitude != null ? [track.technicianLatitude, track.technicianLongitude] : null;

    if (home && !homeMarker.current) homeMarker.current = L.marker(home, { icon: pinIcon("home"), title: "You" }).addTo(map.current);
    if (tech) {
      if (!techMarker.current) techMarker.current = L.marker(tech, { icon: pinIcon("tech"), title: "Technician" }).addTo(map.current);
      else techMarker.current.setLatLng(tech);
    }

    const points = [home, tech].filter(Boolean);
    if (!points.length) return;
    if (!fitted.current || points.length === 2) {
      if (points.length === 2) map.current.fitBounds(L.latLngBounds(points), { padding: [36, 36], maxZoom: 16 });
      else map.current.setView(points[0], 14);
      fitted.current = points.length === 2;
    }
  }, [track]);

  if (error) return html`<div className="alert alert-warning" style=${{ marginTop: 12, marginBottom: 0 }}><span className="alert-text">${error}</span></div>`;

  const hasTech = track?.technicianLatitude != null;
  const onSite = (track?.status || status) === "IN_PROGRESS";

  let headline;
  if (!track) headline = "Loading live location…";
  else if (onSite) headline = "Your technician is on site";
  else if (!hasTech) headline = "Waiting for the technician's location…";
  else if (track.etaMinutes != null) headline = `Arriving in about ${track.etaMinutes} min`;
  else headline = "Technician is on the way";

  return html`
    <div className="track-card">
      <div className="track-head">
        <span className=${`track-pulse ${hasTech && !track?.stale ? "live" : ""}`}></span>
        <div style=${{ minWidth: 0, flex: 1 }}>
          <div className="track-title">${headline}</div>
          <div className="track-sub">
            ${hasTech && track.distanceKm != null ? `${track.distanceKm} km away · ` : ""}
            ${hasTech ? (track.stale ? `last seen ${agoText(track.locationUpdatedAt)}` : `updated ${agoText(track.locationUpdatedAt)}`) : "The map appears when they share their GPS"}
          </div>
        </div>
        <${Icon} name="navigate" size=${18} />
      </div>
      ${window.L
        ? html`<div ref=${mapEl} className=${`track-map ${compact ? "compact" : ""}`} role="img" aria-label="Map showing the technician and your location"></div>`
        : html`<p className="hint">Map unavailable (couldn't load the map library).</p>`}
    </div>
  `;
}
