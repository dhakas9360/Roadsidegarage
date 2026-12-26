package com.example.Garage.service;

import com.example.Garage.Model.Booking;
import com.example.Garage.Model.Garage;
import com.example.Garage.Model.GarageMember;
import com.example.Garage.Repository.BookingRepo;
import com.example.Garage.Repository.GarageMemberRepo;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Service
public class AssignmentService {

    private final GarageMemberRepo garageMemberRepo;
    private final BookingRepo bookingRepo;
    @lombok.Getter
    private final int maxActiveJobs;

    public AssignmentService(GarageMemberRepo garageMemberRepo, BookingRepo bookingRepo,
                             @Value("${garage.assignment.max-active-jobs:3}") int maxActiveJobs) {
        this.garageMemberRepo = garageMemberRepo;
        this.bookingRepo = bookingRepo;
        this.maxActiveJobs = maxActiveJobs;
    }

    /**
     * Picks the best available technician at the booking's garage, ranked by
     * rating (highest first), then by current workload (least busy first).
     * Technicians already at the concurrent-job cap are skipped, so the top-rated
     * technician doesn't receive every job while others sit idle.
     * Returns null if no technician has capacity — the booking then waits in the
     * UNASSIGNED queue and is auto-dispatched once someone frees up.
     *
     * Only tow drivers get tows, and someone out with the truck gets nothing else until they're back.
     * For a tow the least busy driver goes first: the customer is stuck and can't wait for other jobs.
     */
    public GarageMember assignTechnician(Booking booking) {
        Garage garage = booking.getGarage();
        boolean tow = booking.getTow() != null;
        Set<Long> towing = new HashSet<>(bookingRepo.findTechniciansWithTow(garage.getId(), BookingService.TECHNICIAN_ACTIVE_STATUSES));
        Comparator<GarageMember> bestRated = Comparator.comparing((GarageMember m) -> m.getRating() == null ? 0.0 : m.getRating()).reversed();
        Comparator<GarageMember> leastBusy = Comparator.comparing(AssignmentService::activeJobs);
        return garageMemberRepo.findByGarageAndAvailableTrueAndApprovedTrue(garage).stream()
                .filter(m -> activeJobs(m) < maxActiveJobs)
                .filter(m -> !towing.contains(m.getId()))
                .filter(m -> !tow || m.isCanTow())
                .min((tow ? leastBusy.thenComparing(bestRated) : bestRated.thenComparing(leastBusy)).thenComparing(GarageMember::getId))
                .orElse(null);
    }

    /** Has a tow that isn't finished yet. */
    public boolean isTowing(GarageMember technician) {
        return bookingRepo.findTechniciansWithTow(technician.getGarage().getId(), BookingService.TECHNICIAN_ACTIVE_STATUSES).contains(technician.getId());
    }

    private static int activeJobs(GarageMember m) {
        return m.getActiveJobs() == null ? 0 : m.getActiveJobs();
    }
}
