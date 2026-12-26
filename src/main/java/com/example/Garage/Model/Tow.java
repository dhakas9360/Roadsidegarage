package com.example.Garage.Model;

import com.example.Garage.service.GeoUtils;
import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.ToString;

import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.Set;

/**
 * The towing part of a booking: the rate, where the vehicle goes, and who has agreed to that.
 *
 * The destination is a garage in the app, or just a place (a garage that isn't in the app, or home). The truck
 * may only leave once the customer has agreed to it and, when it's a garage in the app, that garage has too.
 */
@Entity
@Table(name = "tows")
@Data
@NoArgsConstructor
public class Tow {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // the garage's rate at the time of booking
    @Column(nullable = false)
    private Double basePrice;
    @Column(nullable = false)
    private Double includedKm;
    @Column(nullable = false)
    private Double perKm;

    // the destination; name is null until somebody has picked one
    @ManyToOne
    @JoinColumn(name = "drop_garage_id")
    private Garage garage;
    @Column(name = "drop_name")
    private String name;
    @Column(name = "drop_address")
    private String address;
    @Column(name = "drop_latitude")
    private Double latitude;
    @Column(name = "drop_longitude")
    private Double longitude;
    private Double km;
    private Double price;
    // what that garage lists for the repair; null when it has no price for it
    private Double repairPrice;

    /** Goes up with every new destination, so nobody can agree to one they haven't seen. */
    private int proposal = 0;
    private boolean customerAgreed = false;
    private boolean garageAgreed = false;

    // the vehicle is on the truck and on its way there
    private LocalDateTime loadedAt;

    @JsonIgnore
    @ToString.Exclude
    @EqualsAndHashCode.Exclude
    @ElementCollection
    @CollectionTable(name = "tow_refusals", joinColumns = @JoinColumn(name = "tow_id"))
    @Column(name = "garage_id")
    private Set<Long> refusedBy = new HashSet<>();

    // filled in only for the driver, who may need to call the garage; not persisted
    @Transient
    private String garagePhone;

    public Tow(GarageTowPrice rate) {
        basePrice = rate.getBasePrice();
        includedKm = rate.getIncludedKm();
        perKm = rate.getPerKm();
    }

    public boolean hasDestination() {
        return name != null;
    }

    /** Everyone who has to agree has: the vehicle can be loaded. */
    public boolean isReady() {
        return hasDestination() && customerAgreed && garageAgreed;
    }

    /** A new destination: whoever agreed to the previous one has to agree again. */
    public void setDestination(Garage garage, String name, String address, Double latitude, Double longitude, Double fromLat, Double fromLng) {
        this.garage = garage;
        this.name = name;
        this.address = address;
        this.latitude = latitude;
        this.longitude = longitude;
        km = roadKm(fromLat, fromLng, latitude, longitude);
        price = priceFor(basePrice, includedKm, perKm, km);
        repairPrice = null;
        proposal++;
        customerAgreed = false;
        garageAgreed = false;
    }

    public void clearDestination() {
        garage = null;
        name = null;
        address = null;
        latitude = null;
        longitude = null;
        km = null;
        price = null;
        repairPrice = null;
        proposal++;
        customerAgreed = false;
        garageAgreed = false;
    }

    /** Whole km by road, estimated from the straight line, so the customer knows the price before the truck moves. */
    public static double roadKm(Double fromLat, Double fromLng, Double toLat, Double toLng) {
        return Math.ceil(GeoUtils.haversineKm(fromLat, fromLng, toLat, toLng) * GeoUtils.ROAD_FACTOR);
    }

    public static double priceFor(double basePrice, double includedKm, double perKm, double km) {
        return Math.round(basePrice + perKm * Math.max(0, km - includedKm));
    }
}
