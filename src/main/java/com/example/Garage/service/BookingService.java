package com.example.Garage.service;

import com.example.Garage.Brand;
import com.example.Garage.Model.*;
import com.example.Garage.Repository.*;
import com.example.Garage.exception.ForbiddenActionException;
import com.example.Garage.exception.GarageFullException;
import com.example.Garage.exception.InvalidStateTransitionException;
import com.example.Garage.exception.ResourceNotFoundException;
import com.example.Garage.exception.BadRequestException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

@Service
@RequiredArgsConstructor
@Transactional
public class BookingService {

    /** Statuses in which a booking still occupies the vehicle (job not finished or cancelled). */
    public static final Set<BookingStatus> ACTIVE_STATUSES =
            EnumSet.of(BookingStatus.PENDING, BookingStatus.UNASSIGNED, BookingStatus.ASSIGNED, BookingStatus.EN_ROUTE, BookingStatus.IN_PROGRESS);

    /** Statuses in which the assigned technician counts the booking as one of their active jobs. */
    public static final Set<BookingStatus> TECHNICIAN_ACTIVE_STATUSES =
            EnumSet.of(BookingStatus.ASSIGNED, BookingStatus.EN_ROUTE, BookingStatus.IN_PROGRESS);

    private final BookingRepo bookingRepo;
    private final GarageRepo garageRepo;
    private final VehicleRepo vehicleRepo;
    private final FaultTypeRepo faultTypeRepo;
    private final GarageServicePriceRepo garageServicePriceRepo;
    private final AssignmentService assignmentService;
    private final GarageMemberRepo garageMemberRepo;
    private final NotificationService notificationService;
    private final GarageLocks locks;

    public Booking placeBooking(Long garageId, Long faultTypeId, Long vehicleId, LocalDate date, Long currentUserId,
                                 String serviceAddress, Double serviceLatitude, Double serviceLongitude) {
        // Simultaneous bookings take turns: per garage (daily limit, technician job cap) and per vehicle
        // (one active booking, even when "Book" is tapped repeatedly or at two garages at once).
        locks.lockGarage(garageId);
        locks.lockVehicle(vehicleId);

        Garage garage = garageRepo.findById(garageId)
                .orElseThrow(() -> new ResourceNotFoundException("Garage not found"));
        if (garage.isSuspended()) {
            throw new InvalidStateTransitionException("This garage isn't accepting bookings right now. Please choose another garage.");
        }

        Vehicle vehicle = vehicleRepo.findById(vehicleId)
                .orElseThrow(() -> new ResourceNotFoundException("Vehicle not found"));
        if (!vehicle.getUserId().equals(currentUserId)) {
            throw new ForbiddenActionException("This vehicle does not belong to you");
        }

        FaultType faultType = faultTypeRepo.findById(faultTypeId)
                .orElseThrow(() -> new ResourceNotFoundException("Fault type not found"));

        // one day of grace so a customer whose local "today" is behind the server's timezone isn't rejected
        if (date.isBefore(LocalDate.now().minusDays(1))) {
            throw new BadRequestException("Appointment date cannot be in the past");
        }

        if (bookingRepo.existsByVehicle_IdAndStatusIn(vehicleId, ACTIVE_STATUSES)) {
            throw new InvalidStateTransitionException(
                    "This vehicle already has an active booking. Cancel it or wait until it's completed.");
        }

        long activeCount = bookingRepo.countByGarageAndAppointmentDateAndStatusNot(garage, date, BookingStatus.CANCELLED);
        if (garage.getDailyCapacity() != null && activeCount >= garage.getDailyCapacity()) {
            throw new GarageFullException("Slot unavailable for this date!");
        }

        Double price = garageServicePriceRepo
                .findByGarage_IdAndFaultType_IdAndVehicleType_Id(garageId, faultTypeId, vehicle.getVehicleType().getId())
                .map(GarageServicePrice::getPrice)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "This garage does not offer a price for the selected fault and vehicle type"));

        Booking booking = new Booking();
        booking.setGarage(garage);
        booking.setVehicle(vehicle);
        booking.setFaultType(faultType);
        booking.setAppointmentDate(date);
        booking.setUserId(currentUserId);
        booking.setQuotedPrice(price);
        booking.setServiceAddress(serviceAddress);
        booking.setServiceLatitude(serviceLatitude);
        booking.setServiceLongitude(serviceLongitude);
        booking.setCreatedAt(LocalDateTime.now());
        booking.setStatus(BookingStatus.PENDING);

        Booking saved = bookingRepo.save(booking);

        GarageMember assigned = assignmentService.assignTechnician(saved);
        if (assigned != null) {
            saved = assignToBooking(saved, assigned);
        } else {
            saved.setStatus(BookingStatus.UNASSIGNED);
            saved = bookingRepo.save(saved);
            notificationService.notify(currentUserId,
                    "Your booking at " + garage.getName() + " is pending — we're finding you a technician.", saved.getId());
            notificationService.notify(garage.getOwnerUserId(),
                    "New booking needs a technician: " + faultType.getName().replace("_", " ").toLowerCase() + " at " + garage.getName() + ".",
                    saved.getId());
        }

        return saved;
    }

    public Booking cancelBooking(Long bookingId, Long currentUserId) {
        locks.lockGarageOfBooking(bookingId); // a cancel racing "complete" or a dispatch: one goes first
        Booking booking = bookingRepo.findById(bookingId)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found"));

        boolean isBookingOwner = booking.getUserId().equals(currentUserId);
        boolean isGarageOwner = booking.getGarage().getOwnerUserId() != null
                && booking.getGarage().getOwnerUserId().equals(currentUserId);
        if (!isBookingOwner && !isGarageOwner) {
            throw new ForbiddenActionException("You cannot cancel this booking");
        }
        return cancel(booking, isBookingOwner ? CancelledBy.CUSTOMER : CancelledBy.GARAGE);
    }

    /** A platform admin stepping in (stuck or problem booking): everyone involved is told. */
    public Booking cancelByAdmin(Long bookingId) {
        locks.lockGarageOfBooking(bookingId);
        Booking booking = bookingRepo.findById(bookingId)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found"));
        return cancel(booking, CancelledBy.ADMIN);
    }

    private enum CancelledBy {
        CUSTOMER("the customer"), GARAGE("the garage"), ADMIN(Brand.SUPPORT);
        final String label;
        CancelledBy(String label) { this.label = label; }
    }

    private Booking cancel(Booking booking, CancelledBy by) {
        if (booking.getStatus() == BookingStatus.COMPLETED || booking.getStatus() == BookingStatus.RATED
                || booking.getStatus() == BookingStatus.CANCELLED) {
            throw new InvalidStateTransitionException("Cannot cancel a booking that is " + booking.getStatus());
        }

        GarageMember member = booking.getAssignedMember();
        if (member != null && TECHNICIAN_ACTIVE_STATUSES.contains(booking.getStatus())) {
            member.setActiveJobs(Math.max(0, (member.getActiveJobs() == null ? 0 : member.getActiveJobs()) - 1));
            garageMemberRepo.save(member);
        }

        booking.setStatus(BookingStatus.CANCELLED);
        Booking saved = bookingRepo.save(booking);

        if (by != CancelledBy.CUSTOMER) {
            notificationService.notify(saved.getUserId(),
                    "Your booking at " + saved.getGarage().getName() + " was cancelled by " + by.label + ".", saved.getId());
        }
        if (by == CancelledBy.ADMIN) {
            notificationService.notify(saved.getGarage().getOwnerUserId(),
                    "Booking #" + saved.getId() + " at " + saved.getGarage().getName() + " was cancelled by " + Brand.SUPPORT + ".",
                    saved.getId());
        }
        if (member != null) {
            notificationService.notify(member.getUserId(),
                    "A job assigned to you was cancelled by " + by.label + ".",
                    saved.getId());
            // the technician just freed up a slot -> hand them the next waiting booking, if any
            dispatchWaitingBookings(saved.getGarage().getId());
        }

        return saved;
    }

    /**
     * Auto-dispatch: hands UNASSIGNED bookings at a garage (oldest first) to available technicians.
     * Called whenever technician capacity may have appeared — a technician joins, comes back online,
     * finishes a job, or has a job cancelled — so customers don't sit waiting for the owner to press
     * "retry" manually. Returns the bookings that got assigned.
     */
    @Transactional
    public List<Booking> dispatchWaitingBookings(Long garageId) {
        locks.lockGarage(garageId); // no-op if this transaction already holds it
        List<Booking> dispatched = new ArrayList<>();
        while (true) {
            // a few at a time: a long queue isn't loaded just to find nobody is free. Assigned ones leave the queue.
            List<Booking> next = bookingRepo.findByGarage_IdAndStatusOrderByCreatedAtAsc(garageId, BookingStatus.UNASSIGNED, org.springframework.data.domain.Limit.of(20));
            if (next.isEmpty()) return dispatched;
            for (Booking waiting : next) {
                GarageMember technician = assignmentService.assignTechnician(waiting);
                if (technician == null) return dispatched; // nobody available, the rest keep waiting
                dispatched.add(assignToBooking(waiting, technician));
            }
        }
    }

    /** Retries auto-assignment (by rating) for a booking that was left UNASSIGNED because every technician was busy. */
    public Booking reassign(Long bookingId, Long currentOwnerId) {
        Booking booking = loadOwnedUnassignedBooking(bookingId, currentOwnerId);

        GarageMember assigned = assignmentService.assignTechnician(booking);
        if (assigned == null) {
            return booking; // still nobody available
        }
        return assignToBooking(booking, assigned);
    }

    /** Lets the owner pick a specific technician from their own garage for a stuck booking. */
    public Booking assignTechnicianManually(Long bookingId, Long technicianId, Long currentOwnerId) {
        Booking booking = loadOwnedUnassignedBooking(bookingId, currentOwnerId);

        GarageMember technician = garageMemberRepo.findById(technicianId)
                .orElseThrow(() -> new ResourceNotFoundException("Technician not found"));
        if (!technician.getGarage().getId().equals(booking.getGarage().getId())) {
            throw new ForbiddenActionException("This technician does not belong to the booking's garage");
        }
        if (!technician.isApproved()) {
            throw new InvalidStateTransitionException("Approve this technician in the Team tab before giving them jobs");
        }

        return assignToBooking(booking, technician);
    }

    private Booking loadOwnedUnassignedBooking(Long bookingId, Long currentOwnerId) {
        locks.lockGarageOfBooking(bookingId); // reassign / manual assign vs. auto-dispatch of the same booking
        Booking booking = bookingRepo.findById(bookingId)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found"));
        if (booking.getGarage().getOwnerUserId() == null || !booking.getGarage().getOwnerUserId().equals(currentOwnerId)) {
            throw new ForbiddenActionException("You do not own this garage");
        }
        if (booking.getStatus() != BookingStatus.UNASSIGNED) {
            throw new InvalidStateTransitionException("Only an UNASSIGNED booking can be (re)assigned (current status: " + booking.getStatus() + ")");
        }
        return booking;
    }

    /**
     * A technician goes online/offline (themselves, or taken offline when an admin disables them).
     * Done under the garage lock so it can't overwrite a job counter that changed meanwhile, and
     * coming online immediately picks up bookings waiting in the queue.
     */
    public GarageMember setTechnicianAvailability(Long technicianUserId, boolean available) {
        locks.lockGarageOfTechnician(technicianUserId);
        GarageMember member = garageMemberRepo.findByUserId(technicianUserId)
                .orElseThrow(() -> new ResourceNotFoundException("No technician profile found for this account"));
        member.setAvailable(available);
        GarageMember saved = garageMemberRepo.save(member);
        if (available) dispatchWaitingBookings(saved.getGarage().getId());
        return saved;
    }

    private static final java.security.SecureRandom RANDOM = new java.security.SecureRandom();

    /** Random 4-digit code (0000-9999) the customer reads out to confirm the job is done. */
    public static String newCompletionCode() {
        return String.format("%04d", RANDOM.nextInt(10_000));
    }

    private Booking assignToBooking(Booking booking, GarageMember technician) {
        booking.setAssignedMember(technician);
        booking.setStatus(BookingStatus.ASSIGNED);
        if (booking.getCompletionOtp() == null) booking.setCompletionOtp(newCompletionCode());
        technician.setActiveJobs((technician.getActiveJobs() == null ? 0 : technician.getActiveJobs()) + 1);
        garageMemberRepo.save(technician);
        Booking saved = bookingRepo.save(booking);

        String faultLabel = saved.getFaultType().getName().replace("_", " ").toLowerCase();
        notificationService.notify(saved.getUserId(),
                "Your " + faultLabel + " booking at " + saved.getGarage().getName() + " has been assigned to a technician.",
                saved.getId());
        notificationService.notify(technician.getUserId(),
                "New job: " + faultLabel + (saved.getServiceAddress() != null ? " at " + saved.getServiceAddress() : ""),
                saved.getId());

        return saved;
    }
}
