package com.example.Garage.Model;

import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;

/** What a garage charges to tow one type of vehicle. No row means it doesn't tow those. */
@Entity
@Table(name = "garage_tow_prices", uniqueConstraints = @UniqueConstraint(columnNames = {"garage_id", "vehicle_type_id"}))
@Data
@NoArgsConstructor
public class GarageTowPrice {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @com.fasterxml.jackson.annotation.JsonIgnore
    @ManyToOne(optional = false)
    private Garage garage;

    @ManyToOne(optional = false)
    private VehicleType vehicleType;

    @Column(nullable = false)
    private Double basePrice;
    // the base price covers this many km from the vehicle to where it's dropped off
    @Column(nullable = false)
    private Double includedKm;
    @Column(nullable = false)
    private Double perKm;
}
