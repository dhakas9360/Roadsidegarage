package com.example.Garage.Dto;

import com.example.Garage.Model.BookingStatus;
import com.example.Garage.service.BookingService;

import java.util.List;

/**
 * Totals over all of someone's bookings, counted by the database: the screens only load a page at a time.
 * finished = COMPLETED + RATED, and finishedValue is their total price. today is only set for a garage.
 */
public record BookingSummary(long total, long active, long waiting, long finished, long cancelled,
                             double finishedValue, Long today) {

    /** rows: [status, count, total price] */
    public static BookingSummary of(List<Object[]> rows, Long today) {
        long total = 0, active = 0, waiting = 0, finished = 0, cancelled = 0;
        double value = 0;
        for (Object[] row : rows) {
            BookingStatus status = (BookingStatus) row[0];
            long count = ((Number) row[1]).longValue();
            total += count;
            if (status == null) continue;
            if (BookingService.ACTIVE_STATUSES.contains(status)) active += count;
            if (status == BookingStatus.UNASSIGNED) waiting += count;
            if (status == BookingStatus.CANCELLED) cancelled += count;
            if (status == BookingStatus.COMPLETED || status == BookingStatus.RATED) {
                finished += count;
                value += ((Number) row[2]).doubleValue();
            }
        }
        return new BookingSummary(total, active, waiting, finished, cancelled, value, today);
    }
}
