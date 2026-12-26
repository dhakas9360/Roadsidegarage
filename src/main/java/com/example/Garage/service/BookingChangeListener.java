package com.example.Garage.service;

import com.example.Garage.Model.Booking;
import jakarta.persistence.PostPersist;
import jakarta.persistence.PostUpdate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

/**
 * JPA listener on Booking: whenever a booking is created or changes, tell everyone who can see
 * it (customer, assigned technician, garage owner) so their screens refresh live. Hooking the
 * entity means no code path that changes a booking can forget to publish.
 */
@Component
public class BookingChangeListener {

    // field injection + @Lazy: Hibernate creates the listener while the EntityManagerFactory is
    // still being built, so the service must be resolved on first use, not at construction
    @Autowired
    @Lazy
    private LiveUpdateService liveUpdateService;

    @PostPersist
    @PostUpdate
    public void onChange(Booking booking) {
        if (liveUpdateService == null || booking.getId() == null) return;
        liveUpdateService.bookingChanged(booking);
    }
}
