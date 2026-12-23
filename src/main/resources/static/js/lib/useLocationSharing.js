import { useEffect, useRef, useState } from "react";
import { api } from "../api.js";

const MIN_INTERVAL_MS = 8000; // don't send more often than this…
const MIN_MOVE_M = 25; // …unless the technician has moved at least this far
const MAX_SILENCE_MS = 45000; // and always re-send at least this often, so the customer sees "live"

function metersBetween(a, b) {
  const R = 6371000;
  const toRad = (d) => (d * Math.PI) / 180;
  const dLat = toRad(b.lat - a.lat);
  const dLng = toRad(b.lng - a.lng);
  const h = Math.sin(dLat / 2) ** 2 + Math.cos(toRad(a.lat)) * Math.cos(toRad(b.lat)) * Math.sin(dLng / 2) ** 2;
  return 2 * R * Math.asin(Math.sqrt(h));
}

/**
 * While `active` (the technician has a job on the way / in progress), watch the device GPS and
 * report it to the server, throttled. Returns { state, lastSentAt } where state is
 * idle | locating | sharing | denied | unavailable.
 */
export default function useLocationSharing(active) {
  const [state, setState] = useState("idle");
  const [lastSentAt, setLastSentAt] = useState(null);
  const last = useRef(null); // { lat, lng, at }
  const latest = useRef(null);

  useEffect(() => {
    if (!active) {
      setState("idle");
      return undefined;
    }
    if (!navigator.geolocation) {
      setState("unavailable");
      return undefined;
    }
    setState("locating");
    let cancelled = false;

    const send = (pos, force) => {
      const now = Date.now();
      const prev = last.current;
      const due =
        force ||
        !prev ||
        now - prev.at >= MAX_SILENCE_MS ||
        (now - prev.at >= MIN_INTERVAL_MS && metersBetween(prev, pos) >= MIN_MOVE_M);
      if (!due) return;
      last.current = { ...pos, at: now };
      api
        .put("/api/jobs/location", { latitude: pos.lat, longitude: pos.lng })
        .then(() => {
          if (cancelled) return;
          setState("sharing");
          setLastSentAt(new Date());
        })
        .catch(() => {
          // network blip: allow an immediate retry on the next fix
          last.current = prev;
        });
    };

    const watchId = navigator.geolocation.watchPosition(
      (p) => {
        latest.current = { lat: p.coords.latitude, lng: p.coords.longitude };
        send(latest.current, false);
      },
      (err) => {
        if (cancelled) return;
        setState(err.code === 1 ? "denied" : "unavailable");
      },
      { enableHighAccuracy: true, maximumAge: 5000, timeout: 20000 }
    );
    // a stationary phone may not produce new fixes: keep the customer's view fresh anyway
    const keepAlive = setInterval(() => latest.current && send(latest.current, false), MAX_SILENCE_MS);

    return () => {
      cancelled = true;
      navigator.geolocation.clearWatch(watchId);
      clearInterval(keepAlive);
    };
  }, [active]);

  return { state, lastSentAt };
}
