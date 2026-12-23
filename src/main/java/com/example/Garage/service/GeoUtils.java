package com.example.Garage.service;

/** Small geo helpers shared by garage search and live tracking. */
public final class GeoUtils {

    private static final double EARTH_RADIUS_KM = 6371.0;
    // Straight-line distance understates road distance; ~1.3 is a common rule of thumb in cities.
    private static final double ROAD_FACTOR = 1.3;
    // Conservative average urban driving speed for a service van/bike.
    private static final double AVG_SPEED_KMH = 25.0;

    private GeoUtils() {}

    /** Great-circle distance in km; Double.MAX_VALUE when either point is unknown. */
    public static double haversineKm(Double lat1, Double lon1, Double lat2, Double lon2) {
        if (lat1 == null || lon1 == null || lat2 == null || lon2 == null) return Double.MAX_VALUE;
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return EARTH_RADIUS_KM * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }

    /** Rough driving ETA in whole minutes (at least 1) for a straight-line distance. */
    public static int etaMinutes(double straightLineKm) {
        double roadKm = straightLineKm * ROAD_FACTOR;
        return Math.max(1, (int) Math.ceil(roadKm / AVG_SPEED_KMH * 60));
    }
}
