package com.example.Garage.Controller;

import com.example.Garage.Dto.AdminGarageResponse;
import com.example.Garage.Dto.AdminStatsResponse;
import com.example.Garage.Dto.AdminUserResponse;
import com.example.Garage.Dto.SetEnabledRequest;
import com.example.Garage.Dto.SetSuspendedRequest;
import com.example.Garage.Model.Booking;
import com.example.Garage.Model.BookingStatus;
import com.example.Garage.service.AdminService;
import com.example.Garage.service.CurrentUserService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** Platform admin panel. Every endpoint requires ROLE_ADMIN (see AdminBootstrap for creating the first admin). */
@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
@PreAuthorize("hasAuthority('ROLE_ADMIN')")
public class AdminController {

    private final AdminService adminService;
    private final CurrentUserService currentUserService;

    @GetMapping("/stats")
    public AdminStatsResponse stats() {
        return adminService.stats();
    }

    /** Newest first, at most 500. q matches username, email or phone; role is e.g. ROLE_GARAGE_OWNER. */
    @GetMapping("/users")
    public List<AdminUserResponse> users(@RequestParam(required = false) String q,
                                         @RequestParam(required = false) String role) {
        return adminService.users(q, role);
    }

    /** Disable (block) or re-enable an account. A disabled user is signed out everywhere. */
    @PatchMapping("/users/{id}/enabled")
    public AdminUserResponse setEnabled(@PathVariable Long id, @Valid @RequestBody SetEnabledRequest request) {
        return adminService.setUserEnabled(id, request.enabled(), currentUserService.getCurrentUserId());
    }

    @GetMapping("/garages")
    public List<AdminGarageResponse> garages() {
        return adminService.garages();
    }

    /** Suspend (hide from search, block new bookings) or reinstate a garage. The owner is notified. */
    @PatchMapping("/garages/{id}/suspended")
    public AdminGarageResponse setSuspended(@PathVariable Long id, @Valid @RequestBody SetSuspendedRequest request) {
        return adminService.setGarageSuspended(id, request.suspended());
    }

    /** Newest 300 bookings, optionally only one status. */
    @GetMapping("/bookings")
    public List<Booking> bookings(@RequestParam(required = false) BookingStatus status) {
        return adminService.bookings(status);
    }

    @PatchMapping("/bookings/{id}/cancel")
    public Booking cancelBooking(@PathVariable Long id) {
        return adminService.cancelBooking(id);
    }
}
