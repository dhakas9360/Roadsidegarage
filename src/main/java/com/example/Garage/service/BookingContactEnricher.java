package com.example.Garage.service;

import com.example.Garage.Model.Booking;
import com.example.Garage.Model.GarageMember;
import com.example.Garage.Repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Booking only stores userId / GarageMember.userId, so contact details (name, phone) aren't
 * available on the entity as fetched from the DB. This fills in the @Transient contact fields
 * before a Booking is serialized back to a controller response. A whole list costs one query.
 */
@Service
@RequiredArgsConstructor
public class BookingContactEnricher {

    private final UserRepository userRepository;

    public Booking enrich(Booking booking) {
        if (booking != null) enrich(List.of(booking));
        return booking;
    }

    public List<Booking> enrich(List<Booking> bookings) {
        Set<Long> ids = new HashSet<>();
        for (Booking b : bookings) {
            ids.add(b.getUserId());
            if (b.getAssignedMember() != null) ids.add(b.getAssignedMember().getUserId());
        }
        Map<Long, UserRepository.Contact> contacts = contacts(ids);

        for (Booking b : bookings) {
            UserRepository.Contact customer = contacts.get(b.getUserId());
            if (customer != null) {
                b.setCustomerName(customer.getUsername());
                b.setCustomerPhone(customer.getPhone());
            }
            UserRepository.Contact technician = b.getAssignedMember() == null ? null : contacts.get(b.getAssignedMember().getUserId());
            if (technician != null) {
                b.setTechnicianName(technician.getUsername());
                b.setTechnicianPhone(technician.getPhone());
            }
        }
        return bookings;
    }

    /**
     * For the tow driver only: the number of the garage they're taking a vehicle to (or waiting for an answer
     * from), so they can call it. Only while the tow is active.
     */
    public void revealGaragePhones(List<Booking> jobs) {
        List<Booking> tows = jobs.stream().filter(b -> b.getTow() != null && b.getTow().getGarage() != null
                && BookingService.ACTIVE_STATUSES.contains(b.getStatus())).toList();
        Map<Long, UserRepository.Contact> owners = contacts(tows.stream().map(b -> b.getTow().getGarage().getOwnerUserId()).toList());
        for (Booking b : tows) {
            UserRepository.Contact owner = owners.get(b.getTow().getGarage().getOwnerUserId());
            if (owner != null) b.getTow().setGaragePhone(owner.getPhone());
        }
    }

    /** Same for a garage's team list. */
    public List<GarageMember> enrichMembers(List<GarageMember> members) {
        Map<Long, UserRepository.Contact> contacts = contacts(members.stream().map(GarageMember::getUserId).toList());
        for (GarageMember m : members) {
            UserRepository.Contact c = contacts.get(m.getUserId());
            if (c == null) continue;
            m.setUsername(c.getUsername());
            m.setPhone(c.getPhone());
        }
        return members;
    }

    private Map<Long, UserRepository.Contact> contacts(Collection<Long> ids) {
        Set<Long> known = ids.stream().filter(Objects::nonNull).collect(Collectors.toSet());
        if (known.isEmpty()) return Map.of();
        return userRepository.findContacts(known).stream().collect(Collectors.toMap(UserRepository.Contact::getId, Function.identity()));
    }
}
