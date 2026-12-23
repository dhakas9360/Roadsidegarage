package com.example.Garage.Dto;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** Platform-wide numbers for the admin dashboard. */
public record AdminStatsResponse(Users users, Garages garages, Bookings bookings, Revenue revenue, List<DayCount> last7Days) {

    /** A user with several roles is counted once per role; total counts accounts. */
    public record Users(long total, long customers, long owners, long technicians, long admins, long disabled, long newLast7Days) {}

    public record Garages(long total, long suspended, long withoutPrices, long technicians) {}

    public record Bookings(long total, long active, long waitingForTechnician, long completed, long cancelled,
                           Map<String, Long> byStatus, Double averageRating) {}

    /** Sum of quoted prices of finished (COMPLETED / RATED) jobs. */
    public record Revenue(double total, double last30Days) {}

    public record DayCount(LocalDate date, long bookings) {}
}
