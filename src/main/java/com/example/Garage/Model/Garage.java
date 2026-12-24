package com.example.Garage.Model;

import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;

// UPDATE only the columns that changed, so concurrent writers of different fields (e.g. GPS vs. job counter) can't undo each other
@org.hibernate.annotations.DynamicUpdate
@Entity
@Table(name = "garages")
@Data
@NoArgsConstructor
public class Garage {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // the ROLE_GARAGE_OWNER user that owns this garage
    private Long ownerUserId;

    private String name;
    private String address;
    private Double latitude;
    private Double longitude;
    private Integer dailyCapacity;

    // running average of ratings earned by this garage's technicians
    private Double rating = 0.0;
    private Integer ratingCount = 0;

    // set by a platform admin: hidden from search and closed to new bookings
    private boolean suspended = false;
}
