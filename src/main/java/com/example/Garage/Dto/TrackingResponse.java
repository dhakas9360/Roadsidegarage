package com.example.Garage.Dto;

import com.example.Garage.Model.BookingStatus;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/** Where the technician is relative to the customer, for the live-tracking map. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class TrackingResponse {
    private Long bookingId;
    private BookingStatus status;
    private Double technicianLatitude;
    private Double technicianLongitude;
    private LocalDateTime locationUpdatedAt;
    /** where the technician is heading: the customer, or towingTo once the vehicle is on the truck */
    private Double serviceLatitude;
    private Double serviceLongitude;
    /** straight-line km between technician and service point; null when either is unknown */
    private Double distanceKm;
    /** rough driving ETA; null unless the technician is on the way and both points are known */
    private Integer etaMinutes;
    /** true when the last location report is older than a couple of minutes */
    private boolean stale;
    /** name of the place the vehicle is being towed to; null until it's on the truck */
    private String towingTo;
}
