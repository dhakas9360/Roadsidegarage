package com.example.Garage.service;

import com.example.Garage.Dto.PageOf;
import com.example.Garage.Model.Booking;
import com.example.Garage.Model.BookingStatus;
import com.example.Garage.Repository.BookingRepo;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * Booking lists for a customer, a garage or a technician. The first page has every active booking, however
 * old, plus the newest finished ones: a waiting customer must never be hidden behind "Load more". Further
 * pages (before = the oldest finished id shown so far) continue through the finished ones.
 */
@Service
@RequiredArgsConstructor
public class BookingListService {

    static final Set<BookingStatus> PAST_STATUSES = EnumSet.complementOf(EnumSet.copyOf(BookingService.ACTIVE_STATUSES));
    private static final int DEFAULT_SIZE = 20;
    /** Safety cap; those waiting longest come first. */
    private static final Limit MAX_ACTIVE = Limit.of(500);

    private final BookingRepo bookingRepo;
    private final BookingContactEnricher contactEnricher;

    public PageOf<Booking> ofCustomer(Long userId, Long before, Integer size) {
        return page(before, size,
                () -> bookingRepo.findByUserIdAndStatusInOrderByIdAsc(userId, BookingService.ACTIVE_STATUSES, MAX_ACTIVE),
                (cursor, limit) -> bookingRepo.findByUserIdAndStatusInAndIdLessThanOrderByIdDesc(userId, PAST_STATUSES, cursor, limit));
    }

    public PageOf<Booking> ofGarage(Long garageId, Long before, Integer size) {
        return page(before, size,
                () -> bookingRepo.findByGarage_IdAndStatusInOrderByIdAsc(garageId, BookingService.ACTIVE_STATUSES, MAX_ACTIVE),
                (cursor, limit) -> bookingRepo.findByGarage_IdAndStatusInAndIdLessThanOrderByIdDesc(garageId, PAST_STATUSES, cursor, limit));
    }

    public PageOf<Booking> ofTechnician(Long memberId, Long before, Integer size) {
        return page(before, size,
                () -> bookingRepo.findByAssignedMember_IdAndStatusInOrderByIdAsc(memberId, BookingService.ACTIVE_STATUSES, MAX_ACTIVE),
                (cursor, limit) -> bookingRepo.findByAssignedMember_IdAndStatusInAndIdLessThanOrderByIdDesc(memberId, PAST_STATUSES, cursor, limit));
    }

    private interface Past {
        List<Booking> find(long before, Limit limit);
    }

    private PageOf<Booking> page(Long before, Integer requestedSize, java.util.function.Supplier<? extends Collection<Booking>> active, Past past) {
        int size = PageOf.size(requestedSize, DEFAULT_SIZE);
        PageOf<Booking> finished = PageOf.of(past.find(PageOf.cursor(before), Limit.of(size + 1)), size);
        List<Booking> items = new ArrayList<>(finished.items());
        if (before == null) {
            items.addAll(active.get());
            items.sort(Comparator.comparing(Booking::getId).reversed());
        }
        return new PageOf<>(contactEnricher.enrich(items), finished.hasMore());
    }
}
