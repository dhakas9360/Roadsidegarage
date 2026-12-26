package com.example.Garage.Controller;

import com.example.Garage.Dto.BookingRequest;
import com.example.Garage.Dto.BookingSummary;
import com.example.Garage.Dto.PageOf;
import com.example.Garage.Dto.RateBookingRequest;
import com.example.Garage.Dto.TrackingResponse;
import com.example.Garage.Model.Booking;
import com.example.Garage.Model.BookingStatus;
import com.example.Garage.Model.Garage;
import com.example.Garage.Repository.BookingRepo;
import com.example.Garage.Repository.GarageRepo;
import com.example.Garage.exception.ForbiddenActionException;
import com.example.Garage.exception.ResourceNotFoundException;
import com.example.Garage.service.BookingContactEnricher;
import com.example.Garage.service.BookingService;
import com.example.Garage.service.CurrentUserService;
import com.example.Garage.service.JobService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/bookings")
@RequiredArgsConstructor
public class BookingController {

    private final BookingService bookingService;
    private final JobService jobService;
    private final BookingRepo bookingRepo;
    private final GarageRepo garageRepo;
    private final CurrentUserService currentUserService;
    private final BookingContactEnricher contactEnricher;
    private final com.example.Garage.service.BookingListService bookingLists;

    @PostMapping("/place")
    @PreAuthorize("hasAuthority('ROLE_USER')")
    public ResponseEntity<?> placeBooking(@Valid @RequestBody BookingRequest request) {
        Booking booking = bookingService.placeBooking(
                request.getGarageId(), request.getFaultTypeId(), request.getVehicleId(),
                request.getAppointmentDate(), currentUserService.getCurrentUserId(),
                request.getServiceAddress(), request.getServiceLatitude(), request.getServiceLongitude());
        return ResponseEntity.ok(revealCode(contactEnricher.enrich(booking)));
    }

    /** All active bookings plus the newest finished ones; ?before=<id> continues through the finished ones. */
    @GetMapping("/my")
    @PreAuthorize("hasAuthority('ROLE_USER')")
    public ResponseEntity<List<Booking>> myBookings(@RequestParam(required = false) Long before,
                                                    @RequestParam(required = false) Integer size) {
        PageOf<Booking> page = bookingLists.ofCustomer(currentUserService.getCurrentUserId(), before, size);
        page.items().forEach(this::revealCode);
        return page.toResponse();
    }

    @GetMapping("/my/summary")
    @PreAuthorize("hasAuthority('ROLE_USER')")
    public BookingSummary mySummary() {
        return BookingSummary.of(bookingRepo.summaryOfCustomer(currentUserService.getCurrentUserId()), null);
    }

    /** Live position of the assigned technician + ETA, for the booking's customer or garage owner. */
    @GetMapping("/{id}/tracking")
    @PreAuthorize("hasAuthority('ROLE_USER') or hasAuthority('ROLE_GARAGE_OWNER')")
    public ResponseEntity<TrackingResponse> tracking(@PathVariable Long id) {
        return ResponseEntity.ok(jobService.tracking(id, currentUserService.getCurrentUserId()));
    }

    /**
     * The completion code is for the customer's eyes only (they read it out when the job is done),
     * so it is copied into the response only on the customer's own endpoints, and only while the
     * job can still be completed.
     */
    private Booking revealCode(Booking booking) {
        if (CODE_VISIBLE.contains(booking.getStatus())) booking.setCompletionCode(booking.getCompletionOtp());
        return booking;
    }

    private static final java.util.Set<BookingStatus> CODE_VISIBLE =
            java.util.EnumSet.of(BookingStatus.ASSIGNED, BookingStatus.EN_ROUTE, BookingStatus.IN_PROGRESS);

    /** All active bookings plus the newest finished ones; ?before=<id> continues through the finished ones. */
    @GetMapping("/garage/{garageId}")
    @PreAuthorize("hasAuthority('ROLE_GARAGE_OWNER')")
    public ResponseEntity<List<Booking>> bookingsByGarage(@PathVariable Long garageId,
                                                          @RequestParam(required = false) Long before,
                                                          @RequestParam(required = false) Integer size) {
        assertOwnsGarage(garageId);
        return bookingLists.ofGarage(garageId, before, size).toResponse();
    }

    /** Totals for the garage page; date is "today" where the owner is. */
    @GetMapping("/garage/{garageId}/summary")
    @PreAuthorize("hasAuthority('ROLE_GARAGE_OWNER')")
    public BookingSummary garageSummary(@PathVariable Long garageId, @RequestParam(required = false) java.time.LocalDate date) {
        assertOwnsGarage(garageId);
        long today = bookingRepo.countByGarage_IdAndAppointmentDateAndStatusNotAndTowIsNull(garageId,
                date != null ? date : java.time.LocalDate.now(), BookingStatus.CANCELLED);
        return BookingSummary.of(bookingRepo.summaryOfGarage(garageId), today);
    }

    private void assertOwnsGarage(Long garageId) {
        Garage garage = garageRepo.findById(garageId).orElseThrow(() -> new ResourceNotFoundException("Garage not found"));
        if (!garage.getOwnerUserId().equals(currentUserService.getCurrentUserId())) {
            throw new ForbiddenActionException("You do not own this garage");
        }
    }

    @PatchMapping("/{id}/cancel")
    @PreAuthorize("hasAuthority('ROLE_USER') or hasAuthority('ROLE_GARAGE_OWNER')")
    public ResponseEntity<?> cancelBooking(@PathVariable Long id) {
        return ResponseEntity.ok(contactEnricher.enrich(bookingService.cancelBooking(id, currentUserService.getCurrentUserId())));
    }

    @PatchMapping("/{id}/reassign")
    @PreAuthorize("hasAuthority('ROLE_GARAGE_OWNER')")
    public ResponseEntity<?> reassign(@PathVariable Long id) {
        return ResponseEntity.ok(contactEnricher.enrich(bookingService.reassign(id, currentUserService.getCurrentUserId())));
    }

    @PatchMapping("/{id}/assign")
    @PreAuthorize("hasAuthority('ROLE_GARAGE_OWNER')")
    public ResponseEntity<?> assignTechnician(@PathVariable Long id, @RequestParam Long technicianId) {
        Booking booking = bookingService.assignTechnicianManually(id, technicianId, currentUserService.getCurrentUserId());
        return ResponseEntity.ok(contactEnricher.enrich(booking));
    }

    @PostMapping("/{id}/rate")
    @PreAuthorize("hasAuthority('ROLE_USER')")
    public ResponseEntity<?> rateBooking(@PathVariable Long id, @Valid @RequestBody RateBookingRequest request) {
        Booking booking = jobService.rateBooking(id, currentUserService.getCurrentUserId(), request.getRating(), request.getComment());
        return ResponseEntity.ok(contactEnricher.enrich(booking));
    }
}
