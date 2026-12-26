package com.example.Garage.service;

import com.example.Garage.Dto.TrackingResponse;
import com.example.Garage.Model.Booking;
import com.example.Garage.Model.BookingStatus;
import com.example.Garage.Model.Garage;
import com.example.Garage.Model.GarageMember;
import com.example.Garage.Model.Tow;
import com.example.Garage.Repository.BookingRepo;
import com.example.Garage.Repository.GarageMemberRepo;
import com.example.Garage.Repository.GarageRepo;
import com.example.Garage.exception.BadRequestException;
import com.example.Garage.exception.ForbiddenActionException;
import com.example.Garage.exception.InvalidStateTransitionException;
import com.example.Garage.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
@RequiredArgsConstructor
@Transactional
public class JobService {

    /** Wrong codes allowed before the code is replaced (stops a technician guessing all 10,000). */
    static final int MAX_CODE_FAILURES = 5;
    /** A location report older than this is shown to the customer as "last seen …". */
    static final Duration LOCATION_STALE_AFTER = Duration.ofMinutes(2);
    /** Bookings during which the technician's live location is shared with the customer. */
    static final Set<BookingStatus> TRACKABLE = EnumSet.of(BookingStatus.EN_ROUTE, BookingStatus.IN_PROGRESS);

    private final BookingRepo bookingRepo;
    private final GarageMemberRepo garageMemberRepo;
    private final GarageRepo garageRepo;
    private final NotificationService notificationService;
    private final BookingService bookingService;
    private final LiveUpdateService liveUpdateService;
    private final GarageLocks locks;

    public GarageMember getTechnicianForUser(Long userId) {
        return garageMemberRepo.findByUserId(userId)
                .orElseThrow(() -> new ResourceNotFoundException("No technician profile found for this account"));
    }

    private Booking loadAssignedBooking(Long bookingId, GarageMember technician) {
        Booking booking = bookingRepo.findById(bookingId)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found"));
        if (booking.getAssignedMember() == null || !booking.getAssignedMember().getId().equals(technician.getId())) {
            throw new ForbiddenActionException("This job is not assigned to you");
        }
        return booking;
    }

    private static String faultLabel(Booking booking) {
        return booking.jobLabel();
    }

    /** On the way to the customer, or with the customer's vehicle on the truck. */
    private static boolean isDriving(Booking booking) {
        return booking.getStatus() == BookingStatus.EN_ROUTE || (booking.getTow() != null && booking.getTow().getLoadedAt() != null);
    }
    /** ASSIGNED -> EN_ROUTE: the technician has set off; the customer can now follow them live. */
    public Booking departJob(Long bookingId, Long technicianUserId) {
        locks.lockGarageOfTechnician(technicianUserId);
        GarageMember technician = getTechnicianForUser(technicianUserId);
        Booking booking = loadAssignedBooking(bookingId, technician);

        if (booking.getStatus() != BookingStatus.ASSIGNED) {
            throw new InvalidStateTransitionException("Only an ASSIGNED job can be started on the way (current status: " + booking.getStatus() + ")");
        }
        if (booking.isAtGarage()) {
            throw new InvalidStateTransitionException("The vehicle is already at the garage. You can start right away.");
        }
        booking.setStatus(BookingStatus.EN_ROUTE);
        booking.setDepartedAt(LocalDateTime.now());
        ensureCompletionCode(booking);
        Booking saved = bookingRepo.save(booking);
        notificationService.notify(saved.getUserId(),
                saved.getTow() != null ? "Your tow truck is on the way. Track it live in My bookings."
                        : "Your technician is on the way for your " + faultLabel(saved) + ". Track them live in My bookings.",
                saved.getId());
        return saved;
    }

    /** ASSIGNED or EN_ROUTE -> IN_PROGRESS: the technician has arrived and started work. */
    public Booking acceptJob(Long bookingId, Long technicianUserId) {
        locks.lockGarageOfTechnician(technicianUserId);
        GarageMember technician = getTechnicianForUser(technicianUserId);
        Booking booking = loadAssignedBooking(bookingId, technician);

        if (booking.getStatus() != BookingStatus.ASSIGNED && booking.getStatus() != BookingStatus.EN_ROUTE) {
            throw new InvalidStateTransitionException("Only an ASSIGNED or EN_ROUTE job can be started (current status: " + booking.getStatus() + ")");
        }

        booking.setStatus(BookingStatus.IN_PROGRESS);
        booking.setStartedAt(LocalDateTime.now());
        ensureCompletionCode(booking);
        Booking saved = bookingRepo.save(booking);
        notificationService.notify(saved.getUserId(),
                arrivedMessage(saved), saved.getId());
        return saved;
    }

    private static String arrivedMessage(Booking booking) {
        String code = booking.getCompletionOtp();
        if (booking.getTow() != null) {
            return "Your tow truck has arrived. " + (booking.getTow().hasDestination() ? "It takes your vehicle to " + booking.getTow().getName() + "."
                    : "The driver will look at your vehicle and suggest a garage.") + " When it's dropped off, give the driver your completion code " + code + ".";
        }
        return (booking.isAtGarage() ? booking.getGarage().getName() + " started working on your " : "Your technician has arrived and started working on your ")
                + faultLabel(booking) + ". When it's fixed, give them your completion code " + code + ".";
    }

    /**
     * IN_PROGRESS -> COMPLETED, but only with the customer's 4-digit code, so a job can't be
     * closed (and paid for) without the customer confirming it is really fixed.
     *
     * noRollbackFor: a wrong code throws BadRequestException, but the failure counter (and any
     * replacement code + customer notification) must still be saved, or the guess limit never trips.
     */
    @Transactional(noRollbackFor = BadRequestException.class)
    public Booking completeJob(Long bookingId, Long technicianUserId, String code) {
        // completing races a customer cancel and auto-dispatch to this technician: take turns per garage
        locks.lockGaragesOfBooking(bookingId);
        GarageMember technician = getTechnicianForUser(technicianUserId);
        Booking booking = loadAssignedBooking(bookingId, technician);
        if (booking.getStatus() != BookingStatus.IN_PROGRESS) {
            throw new InvalidStateTransitionException("Only an IN_PROGRESS job can be completed (current status: " + booking.getStatus() + ")");
        }
        Tow tow = booking.getTow();
        if (tow != null && tow.getLoadedAt() == null) {
            throw new InvalidStateTransitionException("Load the vehicle and take it to its destination first");
        }
        ensureCompletionCode(booking);

        if (!codesMatch(booking.getCompletionOtp(), code)) {
            int failures = (booking.getCompletionOtpFailures() == null ? 0 : booking.getCompletionOtpFailures()) + 1;
            if (failures >= MAX_CODE_FAILURES) {
                // too many guesses: issue a fresh code to the customer and reset the counter
                booking.setCompletionOtp(BookingService.newCompletionCode());
                booking.setCompletionOtpFailures(0);
                bookingRepo.save(booking);
                notificationService.notify(booking.getUserId(),
                        "Several wrong completion codes were entered for your " + faultLabel(booking)
                                + " job, so we've issued a new code: " + booking.getCompletionOtp() + ". Only share it once the job is done.",
                        booking.getId());
                throw new BadRequestException("Too many wrong codes. The customer has been sent a new code — ask them for it.");
            }
            booking.setCompletionOtpFailures(failures);
            bookingRepo.save(booking);
            int left = MAX_CODE_FAILURES - failures;
            throw new BadRequestException("That code doesn't match. Ask the customer to check the code shown in their app ("
                    + left + (left == 1 ? " try" : " tries") + " left).");
        }

        booking.setStatus(BookingStatus.COMPLETED);
        booking.setCompletedAt(LocalDateTime.now());
        booking.setCompletionOtpFailures(0);

        technician.setActiveJobs(Math.max(0, (technician.getActiveJobs() == null ? 0 : technician.getActiveJobs()) - 1));
        garageMemberRepo.save(technician);

        Booking saved = bookingRepo.save(booking);
        notificationService.notify(saved.getUserId(),
                tow != null ? "Your vehicle is at " + tow.getName() + ". Towing is complete! Please rate your driver."
                        : "Your " + faultLabel(saved) + " job is complete! Please rate your technician.",
                saved.getId());
        if (tow != null && tow.getGarage() != null) bookingService.startRepairAfterTow(saved);
        // technician has spare capacity again -> pick up any booking that was waiting for one
        bookingService.dispatchWaitingBookings(saved.getGarage().getId());
        return saved;
    }

    /** Stores the technician's current position and pushes it to customers who are tracking them. */
    public GarageMember updateLocation(Long technicianUserId, double latitude, double longitude) {
        GarageMember technician = getTechnicianForUser(technicianUserId);
        technician.setLatitude(latitude);
        technician.setLongitude(longitude);
        technician.setLocationUpdatedAt(LocalDateTime.now());
        GarageMember saved = garageMemberRepo.save(technician);

        List<Booking> tracked = bookingRepo.findByAssignedMemberAndStatusIn(saved, TRACKABLE);
        for (Booking b : tracked) {
            if (b.isAtGarage()) continue; // the vehicle is at the garage: nobody is waiting for them on a map
            TrackingResponse t = toTracking(b, saved);
            Map<String, Object> payload = new HashMap<>();
            payload.put("bookingId", b.getId());
            payload.put("latitude", t.getTechnicianLatitude());
            payload.put("longitude", t.getTechnicianLongitude());
            payload.put("distanceKm", t.getDistanceKm());
            payload.put("etaMinutes", t.getEtaMinutes());
            liveUpdateService.sendToUser(b.getUserId(), "location", payload);
        }
        return saved;
    }

    /** Live-tracking view of a booking, for its customer or its garage's owner. */
    @Transactional(readOnly = true)
    public TrackingResponse tracking(Long bookingId, Long currentUserId) {
        Booking booking = bookingRepo.findById(bookingId)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found"));
        boolean isCustomer = booking.getUserId().equals(currentUserId);
        boolean isOwner = booking.getGarage().getOwnerUserId() != null && booking.getGarage().getOwnerUserId().equals(currentUserId);
        if (!isCustomer && !isOwner) {
            throw new ForbiddenActionException("You cannot track this booking");
        }
        if (!TRACKABLE.contains(booking.getStatus()) || booking.getAssignedMember() == null || booking.isAtGarage()) {
            throw new InvalidStateTransitionException("Live tracking is available once the technician is on the way (current status: " + booking.getStatus() + ")");
        }
        return toTracking(booking, booking.getAssignedMember());
    }

    private TrackingResponse toTracking(Booking booking, GarageMember technician) {
        // Only share a position reported during THIS trip. A fix left over from the technician's
        // previous job would show a wrong place and a fake "live" ETA (e.g. when GPS is blocked).
        // The app starts sharing only after "On my way" / "start", so a small skew allowance is enough.
        LocalDateTime tripStart = booking.getDepartedAt() != null ? booking.getDepartedAt() : booking.getStartedAt();
        boolean reported = technician.getLocationUpdatedAt() != null
                && (tripStart == null || !technician.getLocationUpdatedAt().isBefore(tripStart.minusSeconds(30)));
        Double techLat = reported ? technician.getLatitude() : null;
        Double techLng = reported ? technician.getLongitude() : null;

        // where they're heading: the customer, or the garage once the vehicle is on the truck
        Tow tow = booking.getTow();
        boolean onTheTruck = tow != null && tow.getLoadedAt() != null;
        Double toLat = onTheTruck ? tow.getLatitude() : booking.getServiceLatitude();
        Double toLng = onTheTruck ? tow.getLongitude() : booking.getServiceLongitude();
        Double distance = null;
        Integer eta = null;
        if (techLat != null && toLat != null && toLng != null) {
            double km = GeoUtils.haversineKm(techLat, techLng, toLat, toLng);
            distance = Math.round(km * 10) / 10.0;
            if (isDriving(booking)) eta = GeoUtils.etaMinutes(km);
        }
        boolean stale = reported && technician.getLocationUpdatedAt().isBefore(LocalDateTime.now().minus(LOCATION_STALE_AFTER));
        return new TrackingResponse(booking.getId(), booking.getStatus(), techLat, techLng,
                reported ? technician.getLocationUpdatedAt() : null,
                toLat, toLng, distance, eta, stale, onTheTruck ? tow.getName() : null);
    }

    /** Bookings assigned before completion codes existed get one on their next transition. */
    private static void ensureCompletionCode(Booking booking) {
        if (booking.getCompletionOtp() == null) booking.setCompletionOtp(BookingService.newCompletionCode());
    }

    /** Constant-time comparison so response timing doesn't leak how many digits matched. */
    private static boolean codesMatch(String expected, String given) {
        if (expected == null || given == null) return false;
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), given.trim().getBytes(StandardCharsets.UTF_8));
    }

    public Booking rateBooking(Long bookingId, Long currentUserId, int rating, String comment) {
        // duplicate submissions are rated once; ratings at the same garage update its average one at a time
        locks.lockGarageOfBooking(bookingId);
        Booking booking = bookingRepo.findById(bookingId)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found"));

        if (!booking.getUserId().equals(currentUserId)) {
            throw new ForbiddenActionException("You can only rate your own bookings");
        }
        if (booking.getStatus() != BookingStatus.COMPLETED) {
            throw new InvalidStateTransitionException("Only a COMPLETED job can be rated (current status: " + booking.getStatus() + ")");
        }

        booking.setRating(rating);
        booking.setRatingComment(comment);
        booking.setRatedAt(LocalDateTime.now());
        booking.setStatus(BookingStatus.RATED);
        Booking saved = bookingRepo.save(booking);

        GarageMember technician = booking.getAssignedMember();
        if (technician != null) {
            applyRunningAverage(technician, rating);
            garageMemberRepo.save(technician);

            Garage garage = booking.getGarage();
            applyRunningAverage(garage, rating);
            garageRepo.save(garage);

            notificationService.notify(technician.getUserId(), "You received a " + rating + "★ rating from a customer.", saved.getId());
        }

        return saved;
    }

    private void applyRunningAverage(GarageMember technician, int rating) {
        int count = technician.getRatingCount() == null ? 0 : technician.getRatingCount();
        double avg = technician.getRating() == null ? 0.0 : technician.getRating();
        technician.setRating(((avg * count) + rating) / (count + 1));
        technician.setRatingCount(count + 1);
    }

    private void applyRunningAverage(Garage garage, int rating) {
        int count = garage.getRatingCount() == null ? 0 : garage.getRatingCount();
        double avg = garage.getRating() == null ? 0.0 : garage.getRating();
        garage.setRating(((avg * count) + rating) / (count + 1));
        garage.setRatingCount(count + 1);
    }
}
