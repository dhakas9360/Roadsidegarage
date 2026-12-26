// Place names and address search, from OpenStreetMap's free service.
const MAPS = "https://nominatim.openstreetmap.org";

/** "MG Road, Bengaluru" for a point on the map, or null when it can't be looked up. */
export async function placeName(lat, lng) {
  try {
    const res = await fetch(`${MAPS}/reverse?format=json&zoom=17&lat=${lat}&lon=${lng}`);
    const { address: a = {}, display_name } = await res.json();
    const spot = a.road || a.neighbourhood || a.suburb || a.hamlet;
    const town = a.village || a.town || a.city || a.municipality || a.county || a.state_district;
    return [...new Set([spot, town])].filter(Boolean).join(", ") || display_name || null;
  } catch {
    return null;
  }
}

/** Places matching a typed address: [{ lat, lng, name, detail }]. */
export async function searchPlaces(text) {
  const res = await fetch(`${MAPS}/search?format=json&countrycodes=in&limit=4&q=${encodeURIComponent(text)}`);
  if (!res.ok) throw new Error("search failed");
  return (await res.json()).map((r) => {
    const bits = r.display_name.split(", ");
    return { lat: Number(Number(r.lat).toFixed(5)), lng: Number(Number(r.lon).toFixed(5)), name: bits.slice(0, 2).join(", "), detail: bits.slice(2, 5).join(", ") };
  });
}
