// Shared display helpers so every page labels things the same way.

export const FAULT_EMOJI = {
  BATTERY_ISSUE: "🔋",
  FLAT_TYRE: "🛞",
  BRAKE_PROBLEM: "🛑",
  ENGINE_OVERHEATING: "🌡️",
  ELECTRICAL_FAULT: "⚡",
  ENGINE_REPAIR: "🛠️",
  GEARBOX_PROBLEM: "⚙️",
  ACCIDENT_DAMAGE: "💥",
};

export const VEHICLE_EMOJI = {
  BIKE: "🏍️",
  HATCHBACK: "🚗",
  SEDAN: "🚘",
  SUV: "🚙",
  TRUCK: "🚚",
};

export const ACTIVE_STATUSES = new Set(["PENDING", "UNASSIGNED", "ASSIGNED", "EN_ROUTE", "IN_PROGRESS"]);
/** statuses where the technician's live location is shared */
export const TRACKABLE_STATUSES = new Set(["EN_ROUTE", "IN_PROGRESS"]);
export const FINISHED_STATUSES = new Set(["COMPLETED", "RATED"]);

/** "BATTERY_ISSUE" -> "Battery issue" */
const ACRONYMS = new Set(["SUV"]);

export function humanize(name = "") {
  if (ACRONYMS.has(name)) return name;
  const s = name.replaceAll("_", " ").toLowerCase();
  return s.charAt(0).toUpperCase() + s.slice(1);
}

const inr = new Intl.NumberFormat("en-IN", { style: "currency", currency: "INR", maximumFractionDigits: 0 });
export function money(value) {
  return value == null ? "—" : inr.format(value);
}

/** What a booking is for: "Flat tyre", "Towing", or "Repair" when nobody knows yet what's wrong. */
export function jobTitle(b) {
  if (b.tow) return "Towing";
  return b.faultType ? humanize(b.faultType.name) : "Repair";
}

/** The technician's live location is shown: not for a repair at the garage, where nobody drives to the customer. */
export const isTrackable = (b) => TRACKABLE_STATUSES.has(b.status) && !b.atGarage;

/** "₹800 for the first 5 km, then ₹25 per km" */
export function towRate({ basePrice, includedKm, perKm }) {
  if (!perKm) return `${money(basePrice)}, any distance`;
  return includedKm ? `${money(basePrice)} for the first ${includedKm} km, then ${money(perKm)} per km` : `${money(basePrice)} plus ${money(perKm)} per km`;
}

/** The price of a booking, or why there isn't one yet. */
export function priceText(b) {
  if (b.needsTow) return "Nothing to pay";
  if (b.quotedPrice != null) return `${b.faultType?.workshopOnly && !b.tow ? "From " : ""}${money(b.quotedPrice)}`;
  if (b.tow) return b.tow.price != null ? money(b.tow.price) : `From ${money(b.tow.basePrice)}`;
  return b.atGarage ? "Price after inspection" : "—";
}

/** "2026-11-07" -> "Today" / "Tomorrow" / "Sat, 14 Nov" */
export function friendlyDate(iso) {
  if (!iso) return "";
  const [y, m, d] = iso.split("-").map(Number);
  const date = new Date(y, m - 1, d);
  const today = new Date();
  today.setHours(0, 0, 0, 0);
  const diff = Math.round((date - today) / 86400000);
  if (diff === 0) return "Today";
  if (diff === 1) return "Tomorrow";
  if (diff === -1) return "Yesterday";
  return date.toLocaleDateString(undefined, { weekday: "short", day: "numeric", month: "short" });
}

export function timeAgo(iso) {
  const diffMs = Date.now() - new Date(iso).getTime();
  const mins = Math.floor(diffMs / 60000);
  if (mins < 1) return "just now";
  if (mins < 60) return `${mins} min ago`;
  const hrs = Math.floor(mins / 60);
  if (hrs < 24) return `${hrs} h ago`;
  const days = Math.floor(hrs / 24);
  return days === 1 ? "yesterday" : `${days} days ago`;
}

/** Google Maps directions link for a booking's service location. */
export function mapsLink(lat, lng, address) {
  if (lat != null && lng != null) return `https://www.google.com/maps/dir/?api=1&destination=${lat},${lng}`;
  if (address) return `https://www.google.com/maps/search/?api=1&query=${encodeURIComponent(address)}`;
  return null;
}

/** Local calendar date as YYYY-MM-DD (toISOString() would shift to UTC). */
export function localDate(offsetDays = 0) {
  const d = new Date();
  d.setDate(d.getDate() + offsetDays);
  const pad = (n) => String(n).padStart(2, "0");
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
}

/** Re-runs fn every `ms` while the tab is visible. Returns a cleanup function. */
export function poll(fn, ms) {
  const tick = () => document.visibilityState === "visible" && fn();
  const id = setInterval(tick, ms);
  document.addEventListener("visibilitychange", tick);
  return () => {
    clearInterval(id);
    document.removeEventListener("visibilitychange", tick);
  };
}
