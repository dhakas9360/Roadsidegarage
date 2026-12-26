package com.example.Garage.service;

import com.example.Garage.Brand;
import com.example.Garage.Dto.AdminGarageResponse;
import com.example.Garage.Dto.AdminStatsResponse;
import com.example.Garage.Dto.AdminUserResponse;
import com.example.Garage.Dto.PageOf;
import com.example.Garage.Model.*;
import com.example.Garage.Repository.*;
import com.example.Garage.exception.BadRequestException;
import com.example.Garage.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Platform admin: whole-platform numbers, and stepping in on accounts, garages and bookings. */
@Service
@RequiredArgsConstructor
@Transactional
public class AdminService {

    static final Set<BookingStatus> FINISHED = EnumSet.of(BookingStatus.COMPLETED, BookingStatus.RATED);
    private static final int PAGE_SIZE = 50;

    private final UserRepository userRepository;
    private final GarageRepo garageRepo;
    private final GarageMemberRepo garageMemberRepo;
    private final GarageServicePriceRepo garageServicePriceRepo;
    private final BookingRepo bookingRepo;
    private final BookingService bookingService;
    private final BookingContactEnricher bookingContactEnricher;
    private final NotificationService notificationService;
    private final LiveUpdateService liveUpdateService;

    // ---------------------------------------------------------------- dashboard

    @Transactional(readOnly = true)
    public AdminStatsResponse stats() {
        Map<String, Long> roleCounts = toCountMap(userRepository.countUsersByRole(), r -> (String) r[0]);
        LocalDateTime now = LocalDateTime.now();
        var users = new AdminStatsResponse.Users(
                userRepository.count(),
                roleCounts.getOrDefault("ROLE_USER", 0L),
                roleCounts.getOrDefault("ROLE_GARAGE_OWNER", 0L),
                roleCounts.getOrDefault("ROLE_GARAGE_MEMBER", 0L),
                roleCounts.getOrDefault("ROLE_ADMIN", 0L),
                userRepository.countByEnabledFalse(),
                userRepository.countByCreatedAtAfter(now.minusDays(7)));

        long garageTotal = garageRepo.count();
        var garages = new AdminStatsResponse.Garages(garageTotal, garageRepo.countBySuspendedTrue(),
                garageServicePriceRepo.countGaragesWithoutPrices(), garageMemberRepo.count());

        Map<String, Long> byStatus = new LinkedHashMap<>();
        for (BookingStatus s : BookingStatus.values()) byStatus.put(s.name(), 0L);
        for (Object[] row : bookingRepo.countByStatusGrouped()) {
            if (row[0] != null) byStatus.put(((BookingStatus) row[0]).name(), (Long) row[1]);
        }
        long total = byStatus.values().stream().mapToLong(Long::longValue).sum();
        long active = BookingService.ACTIVE_STATUSES.stream().mapToLong(s -> byStatus.get(s.name())).sum();
        long completed = FINISHED.stream().mapToLong(s -> byStatus.get(s.name())).sum();
        var bookings = new AdminStatsResponse.Bookings(total, active, byStatus.get(BookingStatus.UNASSIGNED.name()),
                completed, byStatus.get(BookingStatus.CANCELLED.name()), byStatus, round1(bookingRepo.averageRating()));

        var revenue = new AdminStatsResponse.Revenue(
                nz(bookingRepo.sumQuotedPrice(FINISHED)),
                nz(bookingRepo.sumQuotedPriceCompletedSince(FINISHED, now.minusDays(30))));

        LocalDate today = LocalDate.now();
        LocalDate firstDay = today.minusDays(6);
        Map<LocalDate, Long> perDay = toCountMap(bookingRepo.countPerDaySince(firstDay.atStartOfDay()), r -> (LocalDate) r[0]);
        List<AdminStatsResponse.DayCount> last7Days = new ArrayList<>();
        for (LocalDate d = firstDay; !d.isAfter(today); d = d.plusDays(1)) {
            last7Days.add(new AdminStatsResponse.DayCount(d, perDay.getOrDefault(d, 0L)));
        }

        return new AdminStatsResponse(users, garages, bookings, revenue, last7Days);
    }

    // ---------------------------------------------------------------- users

    /** Newest first. enabled: null for both; role: null or blank for any; q matches username, email or phone. */
    @Transactional(readOnly = true)
    public PageOf<AdminUserResponse> users(String query, String role, Boolean enabled, Long before, Integer size) {
        int limit = PageOf.size(size, PAGE_SIZE);
        PageOf<User> page = PageOf.of(userRepository.adminPage(PageOf.cursor(before),
                enabled == null ? List.of(true, false) : List.of(enabled),
                role == null ? "" : role.trim().toUpperCase(Locale.ROOT), GarageSearchService.like(query), Limit.of(limit + 1)), limit);

        List<Long> ids = page.items().stream().map(User::getId).toList();
        Map<Long, List<Garage>> garagesByOwner = ids.isEmpty() ? Map.of() : garageRepo.findByOwnerUserIdIn(ids).stream()
                .collect(Collectors.groupingBy(Garage::getOwnerUserId));
        Map<Long, GarageMember> memberByUser = ids.isEmpty() ? Map.of() : garageMemberRepo.findByUserIdIn(ids).stream()
                .collect(Collectors.toMap(GarageMember::getUserId, Function.identity(), (a, b) -> a));
        return new PageOf<>(page.items().stream()
                .map(u -> toUserResponse(u, garagesByOwner.get(u.getId()), memberByUser.get(u.getId())))
                .toList(), page.hasMore());
    }

    public AdminUserResponse setUserEnabled(Long userId, boolean enabled, Long currentAdminId) {
        User user = userRepository.findById(userId).orElseThrow(() -> new ResourceNotFoundException("User not found"));
        if (!enabled && user.getId().equals(currentAdminId)) {
            throw new BadRequestException("You can't disable your own account");
        }
        user.setEnabled(enabled);
        userRepository.save(user);

        GarageMember member = garageMemberRepo.findByUserId(userId).orElse(null);
        if (!enabled) {
            // end their open live connection now; their next request gets a 401 and they're signed out
            liveUpdateService.disconnectUser(userId);
            if (member != null && member.isAvailable()) {
                // a blocked technician must not be handed new jobs by auto-dispatch (locked like any availability change)
                member = bookingService.setTechnicianAvailability(userId, false);
            }
        }
        return toUserResponse(user, garageRepo.findByOwnerUserId(userId), member);
    }

    // ---------------------------------------------------------------- garages

    /** Newest first. suspended: null for both; unpriced: only garages without prices; q matches name, address or owner. */
    @Transactional(readOnly = true)
    public PageOf<AdminGarageResponse> garages(String query, Boolean suspended, boolean unpriced, Long before, Integer size) {
        int limit = PageOf.size(size, PAGE_SIZE);
        PageOf<Garage> page = PageOf.of(garageRepo.adminPage(PageOf.cursor(before),
                suspended == null ? List.of(true, false) : List.of(suspended), unpriced, GarageSearchService.like(query), Limit.of(limit + 1)), limit);
        GarageCounts counts = garageCounts(page.items());
        return new PageOf<>(page.items().stream().map(g -> toGarageResponse(g, counts)).toList(), page.hasMore());
    }

    public AdminGarageResponse setGarageSuspended(Long garageId, boolean suspended) {
        Garage garage = garageRepo.findById(garageId).orElseThrow(() -> new ResourceNotFoundException("Garage not found"));
        if (garage.isSuspended() != suspended) {
            garage.setSuspended(suspended);
            garageRepo.save(garage);
            notificationService.notify(garage.getOwnerUserId(), suspended
                    ? garage.getName() + " was suspended by " + Brand.SUPPORT + ". It's hidden from search and can't take new bookings. Contact support to resolve this."
                    : garage.getName() + " is active again and visible to customers.", null);
        }
        return toGarageResponse(garage, garageCounts(List.of(garage)));
    }

    // ---------------------------------------------------------------- bookings

    /** Newest first. q matches a booking number ("#12" for exactly that one), customer, technician, garage or number plate. */
    @Transactional(readOnly = true)
    public PageOf<Booking> bookings(BookingStatus status, boolean activeOnly, String query, Long before, Integer size) {
        int limit = PageOf.size(size, PAGE_SIZE);
        Set<BookingStatus> statuses = status != null ? EnumSet.of(status)
                : activeOnly ? BookingService.ACTIVE_STATUSES : EnumSet.allOf(BookingStatus.class);
        String q = query == null ? "" : query.trim();
        if (q.matches("#\\d{1,18}")) { // "#12": exactly that booking
            List<Booking> one = bookingRepo.findById(Long.parseLong(q.substring(1))).filter(b -> statuses.contains(b.getStatus())).map(List::of).orElse(List.of());
            return new PageOf<>(bookingContactEnricher.enrich(one), false);
        }
        List<Booking> rows = q.isEmpty()
                ? bookingRepo.findByStatusInAndIdLessThanOrderByIdDesc(statuses, PageOf.cursor(before), Limit.of(limit + 1))
                : bookingRepo.adminSearch(statuses, PageOf.cursor(before), q.matches("\\d{1,18}") ? Long.parseLong(q) : -1, GarageSearchService.like(q), Limit.of(limit + 1));
        PageOf<Booking> page = PageOf.of(rows, limit);
        return new PageOf<>(bookingContactEnricher.enrich(page.items()), page.hasMore());
    }

    public Booking cancelBooking(Long bookingId) {
        return bookingContactEnricher.enrich(bookingService.cancelByAdmin(bookingId));
    }

    // ---------------------------------------------------------------- helpers

    private record GarageCounts(Map<Long, Long> technicians, Map<Long, Long> prices, Map<Long, Map<BookingStatus, Long>> bookings,
                                Map<Long, UserRepository.Contact> owners) {}

    /** Counts for just these garages, in one query each. */
    private GarageCounts garageCounts(List<Garage> garages) {
        if (garages.isEmpty()) return new GarageCounts(Map.of(), Map.of(), Map.of(), Map.of());
        List<Long> ids = garages.stream().map(Garage::getId).toList();
        Map<Long, Map<BookingStatus, Long>> bookings = new HashMap<>();
        for (Object[] row : bookingRepo.countByGarageAndStatus(ids)) {
            if (row[1] == null) continue;
            bookings.computeIfAbsent((Long) row[0], k -> new EnumMap<>(BookingStatus.class)).put((BookingStatus) row[1], (Long) row[2]);
        }
        Set<Long> ownerIds = garages.stream().map(Garage::getOwnerUserId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, UserRepository.Contact> owners = ownerIds.isEmpty() ? Map.of() : userRepository.findContacts(ownerIds).stream()
                .collect(Collectors.toMap(UserRepository.Contact::getId, Function.identity()));
        return new GarageCounts(toCountMap(garageMemberRepo.countByGarage(ids), r -> (Long) r[0]),
                toCountMap(garageServicePriceRepo.countByGarage(ids), r -> (Long) r[0]), bookings, owners);
    }

    private AdminGarageResponse toGarageResponse(Garage g, GarageCounts c) {
        Map<BookingStatus, Long> b = c.bookings().getOrDefault(g.getId(), Map.of());
        long total = b.values().stream().mapToLong(Long::longValue).sum();
        long active = BookingService.ACTIVE_STATUSES.stream().mapToLong(s -> b.getOrDefault(s, 0L)).sum();
        long done = FINISHED.stream().mapToLong(s -> b.getOrDefault(s, 0L)).sum();
        UserRepository.Contact owner = g.getOwnerUserId() == null ? null : c.owners().get(g.getOwnerUserId());
        return new AdminGarageResponse(g.getId(), g.getName(), g.getAddress(), g.getOwnerUserId(),
                owner == null ? null : owner.getUsername(), owner == null ? null : owner.getPhone(),
                c.technicians().getOrDefault(g.getId(), 0L), c.prices().getOrDefault(g.getId(), 0L),
                total, active, done, g.getRating(), g.getRatingCount(), g.getDailyCapacity(), g.isSuspended());
    }

    private AdminUserResponse toUserResponse(User u, List<Garage> ownedGarages, GarageMember member) {
        List<String> roles = u.getRoles().stream().map(Role::getName).sorted().collect(Collectors.toList());
        List<String> details = new ArrayList<>();
        if (roles.contains("ROLE_ADMIN")) details.add("Platform admin");
        if (ownedGarages != null && !ownedGarages.isEmpty()) {
            details.add("Owns " + ownedGarages.stream().map(Garage::getName).collect(Collectors.joining(", ")));
        }
        if (member != null && member.getGarage() != null) {
            details.add(member.isApproved()
                    ? "Technician at " + member.getGarage().getName() + (member.isAvailable() ? "" : " (offline)")
                    : "Asked to join " + member.getGarage().getName());
        }
        return new AdminUserResponse(u.getId(), u.getUsername(), u.getEmail(), u.getPhone(), roles, u.isEnabled(),
                u.getCreatedAt(), u.getLastLoginAt(), details.isEmpty() ? null : String.join(" · ", details));
    }

    private static <K> Map<K, Long> toCountMap(List<Object[]> rows, Function<Object[], K> key) {
        Map<K, Long> map = new HashMap<>();
        for (Object[] r : rows) if (r[0] != null) map.put(key.apply(r), (Long) r[r.length - 1]);
        return map;
    }

    private static double nz(Double d) {
        return d == null ? 0.0 : d;
    }

    private static Double round1(Double d) {
        return d == null ? null : Math.round(d * 10.0) / 10.0;
    }
}
