package com.example.Garage.service;

import com.example.Garage.Brand;
import com.example.Garage.Dto.AdminGarageResponse;
import com.example.Garage.Dto.AdminStatsResponse;
import com.example.Garage.Dto.AdminUserResponse;
import com.example.Garage.Model.*;
import com.example.Garage.Repository.*;
import com.example.Garage.exception.BadRequestException;
import com.example.Garage.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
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
    private static final int MAX_USERS = 500;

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
        long pricedGarages = garageServicePriceRepo.countByGarage().size();
        var garages = new AdminStatsResponse.Garages(garageTotal, garageRepo.countBySuspendedTrue(),
                Math.max(0, garageTotal - pricedGarages), garageMemberRepo.count());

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
        Map<LocalDate, Long> perDay = bookingRepo.createdAtSince(firstDay.atStartOfDay()).stream()
                .collect(Collectors.groupingBy(LocalDateTime::toLocalDate, Collectors.counting()));
        List<AdminStatsResponse.DayCount> last7Days = new ArrayList<>();
        for (LocalDate d = firstDay; !d.isAfter(today); d = d.plusDays(1)) {
            last7Days.add(new AdminStatsResponse.DayCount(d, perDay.getOrDefault(d, 0L)));
        }

        return new AdminStatsResponse(users, garages, bookings, revenue, last7Days);
    }

    // ---------------------------------------------------------------- users

    @Transactional(readOnly = true)
    public List<AdminUserResponse> users(String query, String role) {
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        Map<Long, List<Garage>> garagesByOwner = garageRepo.findAll().stream()
                .filter(g -> g.getOwnerUserId() != null)
                .collect(Collectors.groupingBy(Garage::getOwnerUserId));
        Map<Long, GarageMember> memberByUser = garageMemberRepo.findAll().stream()
                .collect(Collectors.toMap(GarageMember::getUserId, Function.identity(), (a, b) -> a));

        return userRepository.findAll(Sort.by(Sort.Direction.DESC, "id")).stream()
                .filter(u -> role == null || role.isBlank() || hasRole(u, role))
                .filter(u -> q.isEmpty() || contains(u.getUsername(), q) || contains(u.getEmail(), q) || contains(u.getPhone(), q))
                .limit(MAX_USERS)
                .map(u -> toUserResponse(u, garagesByOwner.get(u.getId()), memberByUser.get(u.getId())))
                .collect(Collectors.toList());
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

    @Transactional(readOnly = true)
    public List<AdminGarageResponse> garages() {
        GarageCounts counts = garageCounts();
        return garageRepo.findAll(Sort.by(Sort.Direction.DESC, "id")).stream()
                .map(g -> toGarageResponse(g, counts))
                .collect(Collectors.toList());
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
        return toGarageResponse(garage, garageCounts());
    }

    // ---------------------------------------------------------------- bookings

    @Transactional(readOnly = true)
    public List<Booking> bookings(BookingStatus status) {
        List<Booking> list = status == null
                ? bookingRepo.findTop300ByOrderByIdDesc()
                : bookingRepo.findTop300ByStatusOrderByIdDesc(status);
        return bookingContactEnricher.enrich(list);
    }

    public Booking cancelBooking(Long bookingId) {
        return bookingContactEnricher.enrich(bookingService.cancelByAdmin(bookingId));
    }

    // ---------------------------------------------------------------- helpers

    private record GarageCounts(Map<Long, Long> technicians, Map<Long, Long> prices, Map<Long, Map<BookingStatus, Long>> bookings,
                                Map<Long, User> owners) {}

    private GarageCounts garageCounts() {
        Map<Long, Long> technicians = garageMemberRepo.findAll().stream()
                .filter(m -> m.getGarage() != null)
                .collect(Collectors.groupingBy(m -> m.getGarage().getId(), Collectors.counting()));
        Map<Long, Long> prices = toCountMap(garageServicePriceRepo.countByGarage(), r -> (Long) r[0]);
        Map<Long, Map<BookingStatus, Long>> bookings = new HashMap<>();
        for (Object[] row : bookingRepo.countByGarageAndStatus()) {
            if (row[0] == null || row[1] == null) continue;
            bookings.computeIfAbsent((Long) row[0], k -> new EnumMap<>(BookingStatus.class)).put((BookingStatus) row[1], (Long) row[2]);
        }
        Map<Long, User> owners = userRepository.findAll().stream().collect(Collectors.toMap(User::getId, Function.identity()));
        return new GarageCounts(technicians, prices, bookings, owners);
    }

    private AdminGarageResponse toGarageResponse(Garage g, GarageCounts c) {
        Map<BookingStatus, Long> b = c.bookings().getOrDefault(g.getId(), Map.of());
        long total = b.values().stream().mapToLong(Long::longValue).sum();
        long active = BookingService.ACTIVE_STATUSES.stream().mapToLong(s -> b.getOrDefault(s, 0L)).sum();
        long done = FINISHED.stream().mapToLong(s -> b.getOrDefault(s, 0L)).sum();
        User owner = g.getOwnerUserId() == null ? null : c.owners().get(g.getOwnerUserId());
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
            details.add("Technician at " + member.getGarage().getName() + (member.isAvailable() ? "" : " (offline)"));
        }
        return new AdminUserResponse(u.getId(), u.getUsername(), u.getEmail(), u.getPhone(), roles, u.isEnabled(),
                u.getCreatedAt(), u.getLastLoginAt(), details.isEmpty() ? null : String.join(" · ", details));
    }

    private static boolean hasRole(User u, String role) {
        return u.getRoles().stream().anyMatch(r -> r.getName().equalsIgnoreCase(role));
    }

    private static boolean contains(String value, String q) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(q);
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
