package com.example.Garage.service;

import com.example.Garage.Model.Garage;
import com.example.Garage.Model.GarageMember;
import com.example.Garage.Model.User;
import com.example.Garage.Repository.GarageMemberRepo;
import com.example.Garage.Repository.GarageRepo;
import com.example.Garage.exception.BadRequestException;
import com.example.Garage.exception.ForbiddenActionException;
import com.example.Garage.exception.InvalidStateTransitionException;
import com.example.Garage.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Who works at a garage. Anyone can sign up as a technician, so asking to join is only a request: until the
 * owner approves it, the technician gets no jobs, because a job shows a customer's name, phone and location.
 */
@Service
@RequiredArgsConstructor
@Transactional
public class GarageTeamService {

    private final GarageMemberRepo garageMemberRepo;
    private final GarageRepo garageRepo;
    private final BookingService bookingService;
    private final NotificationService notificationService;
    private final GarageLocks locks;

    /** A technician asks to join; the owner is told. */
    public GarageMember requestToJoin(User technician, Long garageId, Double latitude, Double longitude) {
        if (garageMemberRepo.findByUserId(technician.getId()).isPresent()) {
            throw new BadRequestException("You're already linked to a garage");
        }
        Garage garage = garageRepo.findById(garageId).orElseThrow(() -> new ResourceNotFoundException("Garage not found"));
        GarageMember member = newMember(garage, technician.getId(), latitude, longitude);
        member.setApproved(false);
        GarageMember saved = garageMemberRepo.save(member);
        notificationService.notify(garage.getOwnerUserId(), technician.getUsername() + " asked to join " + garage.getName()
                + " as a technician. Approve them in the Team tab if you know them.", null);
        return saved;
    }

    /** The owner adds a technician themselves: no further approval needed. */
    public GarageMember addByOwner(Garage garage, Long technicianUserId, Double latitude, Double longitude) {
        GarageMember member = newMember(garage, technicianUserId, latitude, longitude);
        member.setApproved(true);
        GarageMember saved = garageMemberRepo.saveAndFlush(member);
        bookingService.dispatchWaitingBookings(garage.getId());
        return saved;
    }

    /** From now on they get jobs, starting with any booking that is already waiting. */
    public GarageMember approve(Long memberId, Long ownerId) {
        GarageMember member = loadForOwner(memberId, ownerId);
        if (member.isApproved()) return member;
        member.setApproved(true);
        GarageMember saved = garageMemberRepo.saveAndFlush(member);
        notificationService.notify(member.getUserId(), "You're on the team at " + member.getGarage().getName()
                + ". New jobs will show up in My jobs.", null);
        bookingService.dispatchWaitingBookings(member.getGarage().getId());
        return saved;
    }

    /** A new tow driver gets a waiting tow right away. Tows they already have stay theirs. */
    public GarageMember setTowDriver(Long memberId, Long ownerId, boolean canTow) {
        GarageMember member = loadForOwner(memberId, ownerId);
        if (!member.isApproved()) throw new InvalidStateTransitionException("Approve this technician first");
        if (member.isCanTow() == canTow) return member;
        member.setCanTow(canTow);
        GarageMember saved = garageMemberRepo.saveAndFlush(member);
        if (canTow) {
            notificationService.notify(member.getUserId(), "You can now get towing jobs at " + member.getGarage().getName() + ".", null);
            bookingService.dispatchWaitingBookings(member.getGarage().getId());
        }
        return saved;
    }

    public void decline(Long memberId, Long ownerId) {
        GarageMember member = loadForOwner(memberId, ownerId);
        deleteRequest(member);
        notificationService.notify(member.getUserId(), member.getGarage().getName()
                + " didn't accept your request to join. You can ask another garage.", null);
    }

    /** The technician takes their own request back, e.g. they picked the wrong garage. */
    public void withdraw(Long technicianUserId) {
        locks.lockGarageOfTechnician(technicianUserId);
        deleteRequest(garageMemberRepo.findByUserId(technicianUserId)
                .orElseThrow(() -> new ResourceNotFoundException("No technician profile found for this account")));
    }

    private void deleteRequest(GarageMember member) {
        if (member.isApproved()) {
            throw new InvalidStateTransitionException("This technician is already on the team");
        }
        garageMemberRepo.delete(member);
    }

    private GarageMember loadForOwner(Long memberId, Long ownerId) {
        locks.lockGarageOfMember(memberId);
        GarageMember member = garageMemberRepo.findById(memberId).orElseThrow(() -> new ResourceNotFoundException("Technician not found"));
        if (!ownerId.equals(member.getGarage().getOwnerUserId())) {
            throw new ForbiddenActionException("You do not own this garage");
        }
        return member;
    }

    private static GarageMember newMember(Garage garage, Long userId, Double latitude, Double longitude) {
        GarageMember member = new GarageMember();
        member.setGarage(garage);
        member.setUserId(userId);
        member.setLatitude(latitude);
        member.setLongitude(longitude);
        return member;
    }
}
