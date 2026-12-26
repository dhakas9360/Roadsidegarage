package com.example.Garage.Model;

import jakarta.persistence.*;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.LocalDateTime;

// UPDATE only the columns that changed, so concurrent writers of different fields (e.g. GPS vs. job counter) can't undo each other
@org.hibernate.annotations.DynamicUpdate
@Entity
@Table(name = "bookings")
@EntityListeners(com.example.Garage.service.BookingChangeListener.class)
@Data
@NoArgsConstructor
public class Booking {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // the ROLE_USER account that placed the booking
    private Long userId;

    @ManyToOne
    private Garage garage;

    @ManyToOne
    private Vehicle vehicle;

    @ManyToOne
    private FaultType faultType;

    @ManyToOne
    private GarageMember assignedMember;

    private LocalDate appointmentDate;

    @Enumerated(EnumType.STRING)
    private BookingStatus status;

    // set when this booking is a tow; the repair that follows is a booking of its own (towedByBookingId)
    @OneToOne(cascade = CascadeType.ALL)
    @JoinColumn(name = "tow_id")
    private Tow tow;

    // the tow that brought the vehicle to this garage: the repair is done there, nobody drives to the customer
    private Long towedByBookingId;

    // the technician closed it because it can't be fixed at the roadside (status CANCELLED, nothing to pay)
    private boolean needsTow = false;

    // price snapshot at the time of booking, looked up from GarageServicePrice. For a tow: once a destination is agreed
    private Double quotedPrice;

    // where the technician needs to go to do the fix
    private String serviceAddress;
    private Double serviceLatitude;
    private Double serviceLongitude;

    private Integer rating; // 1-5, set once the user rates a completed job
    private String ratingComment;

    private LocalDateTime createdAt;
    private LocalDateTime completedAt;
    private LocalDateTime ratedAt;
    private LocalDateTime departedAt;  // technician set off (EN_ROUTE)
    private LocalDateTime startedAt;   // technician arrived and started (IN_PROGRESS)

    // 4-digit code the customer gives the technician to confirm the job is really done.
    // Never serialized directly: only the booking's own customer sees it, via completionCode below.
    @JsonIgnore
    private String completionOtp;
    @JsonIgnore
    private Integer completionOtpFailures;

    // populated only for the booking's customer (see BookingController); not persisted
    @Transient
    private String completionCode;

    // populated on read by BookingContactEnricher; not persisted
    @Transient
    private String customerName;
    @Transient
    private String customerPhone;
    @Transient
    private String technicianName;
    @Transient
    private String technicianPhone;

    /** The vehicle is already at the garage, so there's no trip to the customer to track. */
    public boolean isAtGarage() {
        return towedByBookingId != null;
    }

    /** "flat tyre", "towing", or "repair" when nobody knows yet what's wrong. For use in a sentence. */
    public String jobLabel() {
        if (tow != null) return "towing";
        return faultType == null ? "repair" : faultType.getName().replace("_", " ").toLowerCase();
    }
}
