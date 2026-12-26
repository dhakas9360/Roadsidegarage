package com.example.Garage.service;

import com.example.Garage.Dto.NearbyGarageResponse;
import com.example.Garage.Dto.PageOf;
import com.example.Garage.Model.Garage;
import com.example.Garage.Model.GarageTowPrice;
import com.example.Garage.Repository.GarageRepo;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** Finding garages: near a place (customers), or by name (technicians looking for theirs). */
@Service
@RequiredArgsConstructor
public class GarageSearchService {

    /** Nobody compares more than this many garages; the nearest ones are kept. */
    public static final int MAX_NEARBY = 100;
    private static final int MAX_BY_NAME = 50;
    private static final double KM_PER_DEGREE = 6371.0 * Math.PI / 180; // same earth radius as GeoUtils

    private final GarageRepo garageRepo;

    /** A garage, how far it is, and what else the lookup returned for it (a price, a tow rate, or null). */
    public record Found<T>(Garage garage, double distanceKm, T extra) {}

    /** The box around a point that the database searches, and how to order what's in it. */
    private interface Lookup {
        List<Object[]> run(double minLat, double maxLat, double minLng, double maxLng, double shrink, Limit limit);
    }

    /** With a fault and vehicle type, only garages that have a price for that combination count. */
    public List<NearbyGarageResponse> nearby(double lat, double lng, double radiusKm, Long faultTypeId, Long vehicleTypeId) {
        List<Found<Double>> found = search(lat, lng, radiusKm, (minLat, maxLat, minLng, maxLng, shrink, limit) ->
                faultTypeId != null && vehicleTypeId != null
                        ? garageRepo.nearestWithPrice(minLat, maxLat, minLng, maxLng, lat, lng, shrink, faultTypeId, vehicleTypeId, limit)
                        : garageRepo.nearest(minLat, maxLat, minLng, maxLng, lat, lng, shrink, limit).stream().map(g -> new Object[]{g, null}).toList());
        return found.stream().map(f -> new NearbyGarageResponse(f.garage(), f.distanceKm(), f.extra())).toList();
    }

    /** Garages that can tow this type of vehicle, with their rate. */
    public List<Found<GarageTowPrice>> nearbyWithTowTruck(double lat, double lng, double radiusKm, Long vehicleTypeId) {
        return search(lat, lng, radiusKm, (minLat, maxLat, minLng, maxLng, shrink, limit) ->
                garageRepo.nearestWithTowTruck(minLat, maxLat, minLng, maxLng, lat, lng, shrink, vehicleTypeId, limit));
    }

    /**
     * The database picks the nearest garages inside a box around the point (which an index can find), then
     * the exact distance decides who is really within the radius.
     */
    @SuppressWarnings("unchecked") // each lookup returns [garage, extra] rows of the type its caller expects
    private static <T> List<Found<T>> search(double lat, double lng, double radiusKm, Lookup lookup) {
        if (!(radiusKm > 0)) radiusKm = 0;
        double dLat = radiusKm / KM_PER_DEGREE;
        double minLat = lat - dLat, maxLat = lat + dLat;
        // a degree of longitude shrinks towards the poles; use the box edge where it is smallest
        double narrowest = Math.cos(Math.toRadians(Math.min(89.9, Math.max(Math.abs(minLat), Math.abs(maxLat)))));
        double dLng = radiusKm / (KM_PER_DEGREE * narrowest);
        double minLng = lng - dLng, maxLng = lng + dLng;
        if (maxLat > 89 || minLat < -89 || minLng < -180 || maxLng > 180) { // box crosses a pole or the date line
            minLng = -180;
            maxLng = 180;
        }
        // how much a degree of longitude counts compared with one of latitude, for ordering by distance
        double shrink = Math.pow(Math.cos(Math.toRadians(lat)), 2);

        List<Object[]> rows = lookup.run(minLat, maxLat, minLng, maxLng, shrink, Limit.of(MAX_NEARBY));

        double within = radiusKm;
        return rows.stream()
                .map(row -> {
                    Garage g = (Garage) row[0];
                    return new Found<>(g, GeoUtils.haversineKm(lat, lng, g.getLatitude(), g.getLongitude()), (T) row[1]);
                })
                .filter(f -> f.distanceKm() <= within)
                .sorted(Comparator.comparingDouble(Found<T>::distanceKm))
                .toList();
    }

    /** Garages whose name or address contains the text, alphabetically; suspended ones are left out. */
    public PageOf<Garage> byName(String query) {
        return PageOf.of(garageRepo.searchByName(like(query), Limit.of(MAX_BY_NAME + 1)), MAX_BY_NAME);
    }

    /** "50% off" -> "%50!% off%": what people type is searched literally. */
    public static String like(String query) {
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        return "%" + q.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
    }
}
