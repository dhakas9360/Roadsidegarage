package com.example.Garage.service;

import com.example.Garage.exception.ResourceNotFoundException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Database row locks that make simultaneous requests take turns.
 *
 * Everything that changes a garage's bookings or its technicians' job counters (placing, assigning,
 * dispatching, cancelling, starting, completing, rating, going online) first locks that garage's row
 * with SELECT ... FOR UPDATE. A second request for the same garage waits there until the first one's
 * transaction commits, then reads the updated data, so "check, then write" can't be interleaved.
 * Requests for different garages don't block each other.
 *
 * Rules that keep this deadlock-free:
 *  - lock first, before reading the rows you're about to check (anything read earlier may be stale);
 *  - a transaction locks at most one garage, and a vehicle only after its garage (placing a booking).
 *
 * The lookups use plain SQL on purpose: they must not load entities into the persistence context
 * before the lock is held.
 */
@Component
public class GarageLocks {

    @PersistenceContext
    private EntityManager em;

    @Transactional(propagation = Propagation.MANDATORY)
    public void lockGarage(Long garageId) {
        lockRow("SELECT id FROM garages WHERE id = ? FOR UPDATE", garageId, "Garage not found");
    }

    /** One vehicle, one active booking: serialises repeated taps, even at different garages. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockVehicle(Long vehicleId) {
        lockRow("SELECT id FROM vehicles WHERE id = ? FOR UPDATE", vehicleId, "Vehicle not found");
    }

    /** Locks the garage a booking belongs to. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockGarageOfBooking(Long bookingId) {
        lockGarage(scalar("SELECT garage_id FROM bookings WHERE id = ?", bookingId, "Booking not found"));
    }

    /** Locks the garage a technician works at. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockGarageOfTechnician(Long technicianUserId) {
        lockGarage(scalar("SELECT garage_id FROM garage_members WHERE user_id = ?", technicianUserId,
                "No technician profile found for this account"));
    }

    /** Locks the garage a team member (or someone asking to join) belongs to. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockGarageOfMember(Long memberId) {
        lockGarage(scalar("SELECT garage_id FROM garage_members WHERE id = ?", memberId, "Technician not found"));
    }

    private void lockRow(String sql, Long id, String notFound) {
        if (id == null || em.createNativeQuery(sql).setParameter(1, id).getResultList().isEmpty()) {
            throw new ResourceNotFoundException(notFound);
        }
    }

    private Long scalar(String sql, Long id, String notFound) {
        List<?> rows = id == null ? List.of() : em.createNativeQuery(sql).setParameter(1, id).getResultList();
        if (rows.isEmpty() || rows.get(0) == null) throw new ResourceNotFoundException(notFound);
        return ((Number) rows.get(0)).longValue();
    }
}
