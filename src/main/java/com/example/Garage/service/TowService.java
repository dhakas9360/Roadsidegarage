package com.example.Garage.service;

import com.example.Garage.Dto.*;
import com.example.Garage.Model.*;
import com.example.Garage.Repository.*;
import com.example.Garage.exception.BadRequestException;
import com.example.Garage.exception.ForbiddenActionException;
import com.example.Garage.exception.InvalidStateTransitionException;
import com.example.Garage.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Towing. A garage with a tow truck gets the request and one of its tow drivers does the job, but the vehicle can
 * go to any garage: the driver, who has seen it, suggests one (or the customer picks), and the truck leaves only
 * when the customer and that garage have both agreed. The price is fixed from the moment there's a destination.
 *
 * Everything that changes a tow locks the garage that sends the truck, like any other change to its bookings.
 */
@Service
@RequiredArgsConstructor
@Transactional
public class TowService {

    /** How far around the vehicle garages are suggested. */
    private static final double SUGGEST_WITHIN_KM = 100;
    /** A destination further than this by road is almost certainly a mistake in the address. */
    static final double MAX_TOW_KM = 500;

    private final BookingRepo bookingRepo;
    private final GarageRepo garageRepo;
    private final GarageMemberRepo garageMemberRepo;
    private final GarageTowPriceRepo towPriceRepo;
    private final GarageServicePriceRepo servicePriceRepo;
    private final VehicleRepo vehicleRepo;
    private final FaultTypeRepo faultTypeRepo;
    private final GarageSearchService garageSearch;
    private final BookingService bookingService;
    private final AssignmentService assignmentService;
    private final BookingContactEnricher contactEnricher;
    private final NotificationService notificationService;
    private final LiveUpdateService liveUpdateService;
    private final GarageLocks locks;

    // ---------------------------------------------------------------- asking for a tow truck

    /** Garages that tow this type of vehicle: those with a free driver first, then the nearest. */
    @Transactional(readOnly = true)
    public List<TowOfferResponse> nearby(double lat, double lng, double radiusKm, Long vehicleTypeId, Double dropLat, Double dropLng) {
        List<GarageSearchService.Found<GarageTowPrice>> found = garageSearch.nearbyWithTowTruck(lat, lng, radiusKm, vehicleTypeId);
        if (found.isEmpty()) return List.of();
        Set<Long> free = new HashSet<>(garageMemberRepo.garagesWithFreeTowDriver(
                found.stream().map(f -> f.garage().getId()).toList(), BookingService.TECHNICIAN_ACTIVE_STATUSES, assignmentService.getMaxActiveJobs()));
        Double km = dropLat == null || dropLng == null ? null : Tow.roadKm(lat, lng, dropLat, dropLng);
        return found.stream()
                .map(f -> {
                    GarageTowPrice p = f.extra();
                    return new TowOfferResponse(f.garage(), f.distanceKm(), p.getBasePrice(), p.getIncludedKm(), p.getPerKm(),
                            free.contains(f.garage().getId()), km,
                            km == null ? null : Tow.priceFor(p.getBasePrice(), p.getIncludedKm(), p.getPerKm(), km));
                })
                .sorted(Comparator.comparing(TowOfferResponse::driverFree).reversed().thenComparingDouble(TowOfferResponse::distanceKm))
                .toList();
    }

    public Booking request(TowRequest request, Long customerId) {
        locks.lockGarage(request.garageId());
        locks.lockVehicle(request.vehicleId());

        Vehicle vehicle = vehicleRepo.findById(request.vehicleId()).orElseThrow(() -> new ResourceNotFoundException("Vehicle not found"));
        Garage garage = garageRepo.findById(request.garageId()).orElseThrow(() -> new ResourceNotFoundException("Garage not found"));
        bookingService.checkCanBook(garage, vehicle, customerId, request.appointmentDate());
        // a driver with a tow gets no other jobs, so one for later would block them until then
        // (+1: the customer's "today" can be the server's tomorrow)
        if (request.appointmentDate().isAfter(LocalDate.now().plusDays(1))) {
            throw new BadRequestException("A tow truck comes right away, so it can't be booked for a later day");
        }
        GarageTowPrice rate = towPriceRepo.findByGarage_IdAndVehicleType_Id(garage.getId(), vehicle.getVehicleType().getId())
                .orElseThrow(() -> new ResourceNotFoundException("This garage doesn't tow this type of vehicle"));

        Booking booking = new Booking();
        booking.setGarage(garage);
        booking.setVehicle(vehicle);
        booking.setFaultType(fault(request.faultTypeId()));
        booking.setAppointmentDate(request.appointmentDate());
        booking.setUserId(customerId);
        booking.setServiceAddress(request.serviceAddress());
        booking.setServiceLatitude(request.serviceLatitude());
        booking.setServiceLongitude(request.serviceLongitude());
        booking.setTow(new Tow(rate));
        if (request.destination() != null) {
            goTo(booking, request.destination());
            booking.getTow().setCustomerAgreed(true); // their own choice, with the price in front of them
            booking.setQuotedPrice(booking.getTow().getPrice());
        }
        return bookingService.submit(booking);
    }

    // ---------------------------------------------------------------- where it goes

    /** Garages near the vehicle: those with a price for this job first, then the others. Never one that already said no. */
    @Transactional(readOnly = true)
    public List<TowGarageOption> garageOptions(Long bookingId, Long userId, Long faultTypeId) {
        Booking booking = load(bookingId);
        assertCustomerOrDriver(booking, userId);
        double lat = booking.getServiceLatitude(), lng = booking.getServiceLongitude();
        Map<Long, Double> repairPrices = new HashMap<>();
        if (faultTypeId != null) {
            garageSearch.nearby(lat, lng, SUGGEST_WITHIN_KM, faultTypeId, booking.getVehicle().getVehicleType().getId())
                    .forEach(g -> repairPrices.put(g.getGarage().getId(), g.getPrice()));
        }
        Tow tow = booking.getTow();
        Set<Long> refused = tow.getRefusedBy();
        return garageSearch.nearby(lat, lng, SUGGEST_WITHIN_KM, null, null).stream()
                .map(NearbyGarageResponse::getGarage)
                .filter(g -> !refused.contains(g.getId()))
                .map(g -> {
                    double km = Tow.roadKm(lat, lng, g.getLatitude(), g.getLongitude());
                    return new TowGarageOption(g, km, Tow.priceFor(tow.getBasePrice(), tow.getIncludedKm(), tow.getPerKm(), km), repairPrices.get(g.getId()));
                })
                .sorted(Comparator.comparing((TowGarageOption o) -> o.repairPrice() == null).thenComparingDouble(TowGarageOption::km))
                .toList();
    }

    /** The driver suggests where to go, or the customer decides. Both and the garage are told, all at the same time. */
    public Booking chooseDestination(Long bookingId, Long userId, TowDestinationRequest request) {
        Booking booking = lockAndLoad(bookingId);
        boolean byCustomer = assertCustomerOrDriver(booking, userId);
        assertNotOnTheTruck(booking);
        if ((request.garageId() == null) == (request.place() == null)) {
            throw new BadRequestException("Pick a garage, or type another place");
        }
        Tow tow = booking.getTow();
        Garage before = tow.getGarage();
        if (request.faultTypeId() != null) booking.setFaultType(fault(request.faultTypeId()));

        if (request.place() != null) {
            goTo(booking, request.place());
        } else {
            goTo(booking, garageRepo.findById(request.garageId()).orElseThrow(() -> new ResourceNotFoundException("Garage not found")));
        }
        tow.setCustomerAgreed(byCustomer);
        booking.setQuotedPrice(byCustomer ? tow.getPrice() : null);
        Booking saved = bookingRepo.save(booking);

        if (before != null && (tow.getGarage() == null || !before.getId().equals(tow.getGarage().getId()))) {
            tellGarage(saved, before, "The " + vehicleLabel(saved) + " isn't coming to " + before.getName() + " after all. It's going somewhere else.");
        }
        if (tow.getGarage() != null && !tow.isGarageAgreed()) {
            tellGarage(saved, tow.getGarage(), "Can " + tow.getGarage().getName() + " take a " + vehicleLabel(saved) + " (" + whatsWrong(saved)
                    + ")? A tow truck is waiting for your answer.");
        }
        if (byCustomer) {
            tellDriver(saved, "The customer wants to go to " + tow.getName() + ". "
                    + (tow.isReady() ? "You can load the vehicle." : "We're asking the garage now."));
        } else {
            notificationService.notify(saved.getUserId(), "Your tow driver suggests " + tow.getName() + ". Towing there costs "
                    + rupees(tow.getPrice()) + ". Open My bookings to agree or choose another garage.", saved.getId());
        }
        return changed(saved);
    }

    /** The customer agrees to what they saw; if it changed meanwhile, they have to look again. */
    public Booking agree(Long bookingId, Long customerId, int proposal) {
        Booking booking = lockAndLoad(bookingId);
        if (!booking.getUserId().equals(customerId)) throw new ForbiddenActionException("This isn't your booking");
        assertSameProposal(booking, proposal);
        Tow tow = booking.getTow();
        if (tow.isCustomerAgreed()) return booking; // tapped twice
        tow.setCustomerAgreed(true);
        booking.setQuotedPrice(tow.getPrice());
        Booking saved = bookingRepo.save(booking);
        tellDriver(saved, "The customer agreed to go to " + tow.getName() + ". "
                + (tow.isReady() ? "You can load the vehicle." : "Waiting for the garage to confirm."));
        return changed(saved);
    }

    /** The garage says whether it can take the vehicle. After a no, somebody has to pick another one. */
    public void answerAsGarage(Long bookingId, Long ownerId, int proposal, boolean accept) {
        Booking booking = lockAndLoad(bookingId);
        Tow tow = booking.getTow();
        if (tow.getGarage() == null || !ownerId.equals(tow.getGarage().getOwnerUserId())) {
            throw new ForbiddenActionException("This vehicle isn't coming to your garage");
        }
        assertSameProposal(booking, proposal);
        Garage garage = tow.getGarage();
        if (accept) {
            if (tow.isGarageAgreed()) return; // tapped twice
            tow.setGarageAgreed(true);
        } else {
            assertNotOnTheTruck(booking);
            tow.getRefusedBy().add(garage.getId());
            tow.clearDestination();
            booking.setQuotedPrice(null);
        }
        Booking saved = bookingRepo.save(booking);
        if (accept) {
            tellDriver(saved, garage.getName() + " can take the vehicle. "
                    + (tow.isReady() ? "You can load it." : "Waiting for the customer to agree."));
            notificationService.notify(saved.getUserId(), garage.getName() + " confirmed it can take your vehicle.", saved.getId());
        } else {
            tellDriver(saved, garage.getName() + " can't take the vehicle. Please suggest another garage.");
            notificationService.notify(saved.getUserId(), garage.getName() + " can't take your vehicle right now. Your driver will suggest another garage, or choose one yourself.", saved.getId());
        }
        changed(saved);
    }

    /** The vehicle is on the truck and leaves; from here the destination is final. */
    public Booking loadVehicle(Long bookingId, Long driverUserId) {
        Booking booking = lockAndLoad(bookingId);
        if (!isDriver(booking, driverUserId)) throw new ForbiddenActionException("This job is not assigned to you");
        if (booking.getStatus() != BookingStatus.IN_PROGRESS) {
            throw new InvalidStateTransitionException("Tap \"I'm here\" first, once you're at the vehicle");
        }
        assertNotOnTheTruck(booking);
        Tow tow = booking.getTow();
        if (!tow.hasDestination()) throw new InvalidStateTransitionException("Pick a garage first");
        if (!tow.isCustomerAgreed()) throw new InvalidStateTransitionException("The customer hasn't agreed to " + tow.getName() + " yet");
        if (!tow.isGarageAgreed()) throw new InvalidStateTransitionException(tow.getName() + " hasn't confirmed yet");
        tow.setLoadedAt(LocalDateTime.now());
        Booking saved = bookingRepo.save(booking);
        notificationService.notify(saved.getUserId(), "Your vehicle is on the way to " + tow.getName()
                + ". Give the driver your completion code once it's there.", saved.getId());
        if (tow.getGarage() != null) {
            tellGarage(saved, tow.getGarage(), "The " + vehicleLabel(saved) + " (" + whatsWrong(saved) + ") is on the way to " + tow.getGarage().getName() + ".");
        }
        return changed(saved);
    }

    // ---------------------------------------------------------------- the garage it's going to

    /** Vehicles another garage's truck is bringing here, or asking about. */
    @Transactional(readOnly = true)
    public List<IncomingTowResponse> incoming(Long garageId, Long ownerId) {
        Garage garage = garageRepo.findById(garageId).orElseThrow(() -> new ResourceNotFoundException("Garage not found"));
        if (!ownerId.equals(garage.getOwnerUserId())) throw new ForbiddenActionException("You do not own this garage");
        List<Booking> bookings = bookingRepo.findIncomingTows(garageId, BookingService.ACTIVE_STATUSES);
        contactEnricher.enrich(bookings);
        return bookings.stream().map(b -> {
            Tow t = b.getTow();
            return new IncomingTowResponse(b.getId(), t.getProposal(), b.getVehicle().getVehicleType().getName(), b.getVehicle().getModel(),
                    b.getVehicle().getLicensePlate(), b.getFaultType() == null ? null : b.getFaultType().getName(), t.getRepairPrice(), t.getKm(),
                    b.getGarage().getName(), t.isGarageAgreed(), t.isCustomerAgreed(), t.getLoadedAt() != null,
                    b.getTechnicianName(), b.getTechnicianPhone());
        }).toList();
    }

    // ---------------------------------------------------------------- helpers

    private void goTo(Booking booking, Garage garage) {
        if (garage.isSuspended()) {
            throw new InvalidStateTransitionException("This garage isn't taking vehicles right now. Please choose another garage.");
        }
        if (booking.getTow().getRefusedBy().contains(garage.getId())) {
            throw new InvalidStateTransitionException(garage.getName() + " already said it can't take this vehicle. Please choose another garage.");
        }
        setDestination(booking, garage, garage.getName(), garage.getAddress(), garage.getLatitude(), garage.getLongitude());
        Tow tow = booking.getTow();
        if (booking.getFaultType() != null) {
            tow.setRepairPrice(servicePriceRepo.findByGarage_IdAndFaultType_IdAndVehicleType_Id(garage.getId(), booking.getFaultType().getId(),
                    booking.getVehicle().getVehicleType().getId()).map(GarageServicePrice::getPrice).orElse(null));
        }
        tow.setGarageAgreed(garage.getId().equals(booking.getGarage().getId())); // its own truck: no need to ask
    }

    private void goTo(Booking booking, TowPlace place) {
        setDestination(booking, null, place.name().trim(), place.address(), place.latitude(), place.longitude());
        booking.getTow().setGarageAgreed(true); // not in the app, so there's nobody to ask
    }

    private static void setDestination(Booking booking, Garage garage, String name, String address, Double lat, Double lng) {
        double km = Tow.roadKm(booking.getServiceLatitude(), booking.getServiceLongitude(), lat, lng);
        if (!(km <= MAX_TOW_KM)) { // written this way round so "not a number" is refused too
            throw new BadRequestException("That's more than " + (int) MAX_TOW_KM + " km away. Please check the address.");
        }
        booking.getTow().setDestination(garage, name, address, lat, lng, booking.getServiceLatitude(), booking.getServiceLongitude());
    }

    private Booking lockAndLoad(Long bookingId) {
        locks.lockGarageOfBooking(bookingId);
        Booking booking = load(bookingId);
        if (!BookingService.ACTIVE_STATUSES.contains(booking.getStatus())) {
            throw new InvalidStateTransitionException("This tow is already " + booking.getStatus().name().toLowerCase());
        }
        return booking;
    }

    private Booking load(Long bookingId) {
        Booking booking = bookingRepo.findById(bookingId).orElseThrow(() -> new ResourceNotFoundException("Booking not found"));
        if (booking.getTow() == null) throw new BadRequestException("This booking isn't a tow");
        return booking;
    }

    private FaultType fault(Long faultTypeId) {
        return faultTypeId == null ? null
                : faultTypeRepo.findById(faultTypeId).orElseThrow(() -> new ResourceNotFoundException("Fault type not found"));
    }

    private static boolean isDriver(Booking booking, Long userId) {
        return booking.getAssignedMember() != null && booking.getAssignedMember().getUserId().equals(userId);
    }

    /** True for the customer, false for the driver; anyone else is refused. */
    private static boolean assertCustomerOrDriver(Booking booking, Long userId) {
        boolean customer = booking.getUserId().equals(userId);
        if (!customer && !isDriver(booking, userId)) throw new ForbiddenActionException("Only the customer and the tow driver can choose the garage");
        return customer;
    }

    private static void assertNotOnTheTruck(Booking booking) {
        if (booking.getTow().getLoadedAt() != null) {
            throw new InvalidStateTransitionException("The vehicle is already on the truck, on the way to " + booking.getTow().getName());
        }
    }

    private static void assertSameProposal(Booking booking, int proposal) {
        if (!booking.getTow().hasDestination() || booking.getTow().getProposal() != proposal) {
            throw new InvalidStateTransitionException("The destination just changed. Please look at it again.");
        }
    }

    private void tellDriver(Booking booking, String message) {
        if (booking.getAssignedMember() != null) notificationService.notify(booking.getAssignedMember().getUserId(), message, booking.getId());
    }

    private void tellGarage(Booking booking, Garage garage, String message) {
        if (!garage.getId().equals(booking.getGarage().getId())) notificationService.notify(garage.getOwnerUserId(), message, booking.getId());
    }

    /** The tow can change without its booking changing, which the booking listener wouldn't notice. */
    private Booking changed(Booking booking) {
        liveUpdateService.bookingChanged(booking);
        return booking;
    }

    static String vehicleLabel(Booking booking) {
        String model = booking.getVehicle().getModel();
        return model != null && !model.isBlank() ? model : booking.getVehicle().getVehicleType().getName().toLowerCase();
    }

    private static String whatsWrong(Booking booking) {
        return booking.getFaultType() == null ? "problem not known yet" : booking.getFaultType().getName().replace("_", " ").toLowerCase();
    }

    private static String rupees(double amount) {
        return "₹" + Math.round(amount);
    }
}
