import { useEffect, useRef, useState } from "react";
import { api } from "../../../api.js";
import { navigate } from "../../../router.js";
import { ACTIVE_STATUSES } from "../../../lib/format.js";
import { placeName } from "../../../lib/places.js";

const LAST_LOCATION_KEY = "roadfix.lastLocation";
const UNNAMED = "Your spot on the map";

// Looks this far first; only if nobody there can do the job, looks further.
const NEAR_KM = 50;
const FAR_KM = 100;

const NO_MATCHES = { status: "idle", garages: [], radiusKm: NEAR_KM, nearbyTotal: 0 };

// The answers so far, kept for a while so coming back from the garage list doesn't lose them.
const KEEP_MS = 15 * 60 * 1000;
const EMPTY = { userId: null, towing: false, faultId: null, vehicleId: null, place: null };
let draft = { ...EMPTY, at: 0 };

/** Start the next request fresh: called once a booking is made. */
export function forgetAnswers() {
  draft = { ...EMPTY, at: 0 };
}

/** Start asking for a tow truck for the vehicle in this booking, with what's already known filled in. */
export function towInstead(booking) {
  const { serviceLatitude: lat, serviceLongitude: lng, serviceAddress: name } = booking;
  const place = lat != null && lng != null ? { lat, lng, name } : null;
  if (place) saveLastPlace(place);
  draft = { userId: booking.userId, towing: true, faultId: booking.faultType?.id ?? null, vehicleId: booking.vehicle.id, place, at: Date.now() };
  navigate(`/customer/home?step=${place ? "drop" : "place"}`);
}

function readLastPlace() {
  try {
    const p = JSON.parse(localStorage.getItem(LAST_LOCATION_KEY));
    return p?.lat && p?.lng ? { lat: Number(p.lat), lng: Number(p.lng), name: p.name || null } : null;
  } catch {
    return null;
  }
}

function saveLastPlace({ lat, lng, name }) {
  try {
    localStorage.setItem(LAST_LOCATION_KEY, JSON.stringify({ lat, lng, name }));
  } catch {}
}

/** The name of the place just chosen, to start off the address of a booking there. "" when it has none. */
export function addressHint(lat, lng) {
  const last = readLastPlace();
  const same = last && last.lat === Number(lat) && last.lng === Number(lng);
  return same && last.name !== UNNAMED ? last.name || "" : "";
}

/** A vehicle can have one booking at a time: ids of those that have one now. */
const busyVehicles = (bookings) => new Set(bookings.filter((b) => ACTIVE_STATUSES.has(b.status)).map((b) => b.vehicle?.id));

/**
 * Everything the "Get help" page knows and does: the customer's vehicles, the three answers
 * (problem, vehicle, place) and the garages that fit them. When the vehicle needs towing, "matches"
 * holds the garages with a tow truck instead, and the problem may stay unknown.
 */
export default function useGetHelp(userId) {
  const [start] = useState(() => (draft.userId === userId && Date.now() - draft.at < KEEP_MS ? draft : EMPTY));
  const [data, setData] = useState(null);
  const [error, setError] = useState(null);
  const [towing, setTowing] = useState(start.towing);
  const [faultId, setFaultId] = useState(start.faultId);
  const [vehicleId, setVehicleId] = useState(start.vehicleId);
  const [place, setPlace] = useState(start.place);
  const [locating, setLocating] = useState(false);
  const [placeError, setPlaceError] = useState(null);
  const [matches, setMatches] = useState(NO_MATCHES);
  // the newest choice of place wins: a slow GPS answer must not replace an address picked meanwhile
  const turn = useRef(0);

  useEffect(() => {
    draft = { userId, towing, faultId, vehicleId, place, at: Date.now() };
  }, [userId, towing, faultId, vehicleId, place]);

  useEffect(() => {
    let gone = false;
    Promise.all([api.get("/api/fault-types"), api.get("/api/vehicles/my"), api.get("/api/bookings/my?size=5")])
      .then(([faults, vehicles, bookings]) => {
        if (gone) return;
        const newestFirst = [...bookings].sort((a, b) => b.id - a.id);
        setData({ faults, vehicles, bookings: newestFirst });
        // the vehicle from the last booking is the likeliest one, unless help is already booked for it
        const busy = busyVehicles(newestFirst);
        const free = vehicles.filter((v) => !busy.has(v.id));
        const usual = free.find((v) => v.id === newestFirst[0]?.vehicle?.id) || free[0] || vehicles[0];
        setVehicleId((id) => (vehicles.some((v) => v.id === id) ? id : usual?.id ?? null));
      })
      .catch((err) => !gone && setError(err.message));
    return () => {
      gone = true;
    };
  }, []);

  const choosePlace = async (next, mine = ++turn.current) => {
    setPlaceError(null);
    setLocating(false);
    setPlace(next);
    saveLastPlace(next);
    if (next.name) return;
    const name = (await placeName(next.lat, next.lng)) || UNNAMED;
    if (mine !== turn.current) return;
    setPlace({ ...next, name });
    saveLastPlace({ ...next, name });
  };

  const locate = ({ quiet } = {}) => {
    if (!navigator.geolocation) {
      if (!quiet) setPlaceError("This browser can't share your location. Type the address instead.");
      return;
    }
    const mine = ++turn.current;
    setPlaceError(null);
    setLocating(true);
    navigator.geolocation.getCurrentPosition(
      ({ coords }) => {
        if (mine !== turn.current) return;
        choosePlace({ lat: Number(coords.latitude.toFixed(5)), lng: Number(coords.longitude.toFixed(5)), name: null }, mine);
      },
      () => {
        if (mine !== turn.current) return;
        setLocating(false);
        if (!quiet) setPlaceError("We couldn't get your location. Allow location for this site, or type the address.");
      },
      { timeout: 8000, maximumAge: 60000 }
    );
  };

  // Already allowed to use GPS: find the customer without asking. Never triggers the browser's question by itself.
  useEffect(() => {
    if (place) return;
    navigator.permissions
      ?.query({ name: "geolocation" })
      .then((p) => p.state === "granted" && turn.current === 0 && locate({ quiet: true }))
      .catch(() => {});
  }, []);

  const bookings = data?.bookings || [];
  const busy = busyVehicles(bookings);
  const vehicle = data?.vehicles.find((v) => v.id === vehicleId) || null;
  const fault = data?.faults.find((f) => f.id === faultId) || null;
  const vehicleTypeId = vehicle?.vehicleType.id;

  useEffect(() => {
    if (!place || !(fault || towing) || !vehicleTypeId) {
      setMatches(NO_MATCHES);
      return undefined;
    }
    let stale = false;
    setMatches((m) => ({ ...m, status: "loading" }));
    const trucks = (radiusKm) =>
      api
        .get(`/api/tows/nearby?lat=${place.lat}&lng=${place.lng}&radiusKm=${radiusKm}&vehicleTypeId=${vehicleTypeId}`)
        .then((list) => list.map((t) => ({ ...t, price: t.basePrice })));
    const near = (radiusKm, forJob) =>
      api.get(`/api/garages/nearby?lat=${place.lat}&lng=${place.lng}&radiusKm=${radiusKm}${forJob ? `&faultTypeId=${fault.id}&vehicleTypeId=${vehicleTypeId}` : ""}`);
    const timer = setTimeout(async () => {
      try {
        let radiusKm = NEAR_KM;
        let garages = await (towing ? trucks(radiusKm) : near(radiusKm, true));
        if (!garages.length) garages = await (towing ? trucks((radiusKm = FAR_KM)) : near((radiusKm = FAR_KM), true));
        const nearbyTotal = garages.length || towing ? garages.length : (await near(FAR_KM, false)).length;
        if (!stale) setMatches({ status: "ready", garages, radiusKm, nearbyTotal });
      } catch {
        if (!stale) setMatches({ ...NO_MATCHES, status: "failed" });
      }
    }, 250);
    return () => {
      stale = true;
      clearTimeout(timer);
    };
  }, [place?.lat, place?.lng, towing || fault?.id, vehicleTypeId]);

  /** On to the garage list; with a garageId, that garage comes first. */
  const seeGarages = (garageId) => {
    const query = new URLSearchParams({ lat: place.lat, lng: place.lng, radiusKm: matches.radiusKm, faultTypeId: fault.id, vehicleTypeId, vehicleId });
    if (garageId) query.set("garageId", garageId);
    navigate(`/customer/results?${query}`);
  };

  /** On to the tow trucks; `drop` is where it should go, or null when the driver suggests a garage. */
  const seeTowTrucks = (drop) => {
    const query = new URLSearchParams({ lat: place.lat, lng: place.lng, radiusKm: matches.radiusKm, vehicleTypeId, vehicleId });
    if (fault) query.set("faultTypeId", fault.id);
    if (drop) {
      query.set("dropName", drop.name);
      query.set("dropAddress", drop.detail || "");
      query.set("dropLat", drop.lat);
      query.set("dropLng", drop.lng);
    }
    navigate(`/customer/tow-trucks?${query}`);
  };

  return {
    loading: !data && !error,
    error,
    faults: data?.faults || [],
    vehicles: data?.vehicles || [],
    activeBooking: bookings.find((b) => ACTIVE_STATUSES.has(b.status)) || null,
    fault,
    towing,
    /** Some problems can only be fixed at a garage: for those the next step is a tow truck. */
    pickFault: (id) => {
      setFaultId(id);
      setTowing(Boolean(data.faults.find((f) => f.id === id)?.workshopOnly));
    },
    pickTowing: () => {
      setFaultId(null);
      setTowing(true);
    },
    vehicle,
    isBusy: (v) => busy.has(v.id),
    vehicleBusy: Boolean(vehicle && busy.has(vehicle.id)),
    pickVehicle: setVehicleId,
    place,
    lastPlace: place ? null : readLastPlace(),
    choosePlace,
    clearPlace: () => {
      turn.current++;
      setLocating(false);
      setPlace(null);
    },
    locate,
    locating,
    placeError,
    matches,
    cheapest: matches.garages.reduce((low, g) => (g.price != null && (low == null || g.price < low) ? g.price : low), null),
    canContinue: Boolean((fault || towing) && vehicle && !busy.has(vehicle.id) && place && (matches.status === "failed" || (matches.status === "ready" && matches.garages.length))),
    seeGarages,
    seeTowTrucks,
  };
}
