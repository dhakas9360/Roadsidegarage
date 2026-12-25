package com.example.Garage.Repository;

import com.example.Garage.Model.Booking;
import com.example.Garage.Model.BookingStatus;
import com.example.Garage.Model.Garage;
import com.example.Garage.Model.GarageMember;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

/**
 * Lists sent to the screens use the "details" graph: garage, vehicle, fault and technician come with the
 * bookings in one query instead of several queries per booking.
 */
@Repository
public interface BookingRepo extends JpaRepository<Booking, Long> {
    long countByGarageAndAppointmentDateAndStatusNot(Garage garage, LocalDate appointmentDate, BookingStatus excludedStatus);
    long countByGarage_IdAndAppointmentDateAndStatusNot(Long garageId, LocalDate appointmentDate, BookingStatus excludedStatus);
    List<Booking> findByAssignedMemberAndStatusIn(GarageMember assignedMember, Collection<BookingStatus> statuses);
    boolean existsByVehicle_IdAndStatusIn(Long vehicleId, Collection<BookingStatus> statuses);
    List<Booking> findByGarage_IdAndStatusOrderByCreatedAtAsc(Long garageId, BookingStatus status, Limit limit);
    List<Booking> findByGarage_IdAndStatusAndRatedAtBetween(Long garageId, BookingStatus status, LocalDateTime start, LocalDateTime end);

    // ---- lists (see BookingListService): everything active, and finished ones a page at a time ----

    @EntityGraph(attributePaths = {"garage", "vehicle.vehicleType", "faultType", "assignedMember.garage"}, type = EntityGraph.EntityGraphType.LOAD)
    List<Booking> findByUserIdAndStatusInOrderByIdAsc(Long userId, Collection<BookingStatus> statuses, Limit limit);

    @EntityGraph(attributePaths = {"garage", "vehicle.vehicleType", "faultType", "assignedMember.garage"}, type = EntityGraph.EntityGraphType.LOAD)
    List<Booking> findByUserIdAndStatusInAndIdLessThanOrderByIdDesc(Long userId, Collection<BookingStatus> statuses, Long before, Limit limit);

    @EntityGraph(attributePaths = {"garage", "vehicle.vehicleType", "faultType", "assignedMember.garage"}, type = EntityGraph.EntityGraphType.LOAD)
    List<Booking> findByGarage_IdAndStatusInOrderByIdAsc(Long garageId, Collection<BookingStatus> statuses, Limit limit);

    @EntityGraph(attributePaths = {"garage", "vehicle.vehicleType", "faultType", "assignedMember.garage"}, type = EntityGraph.EntityGraphType.LOAD)
    List<Booking> findByGarage_IdAndStatusInAndIdLessThanOrderByIdDesc(Long garageId, Collection<BookingStatus> statuses, Long before, Limit limit);

    @EntityGraph(attributePaths = {"garage", "vehicle.vehicleType", "faultType", "assignedMember.garage"}, type = EntityGraph.EntityGraphType.LOAD)
    List<Booking> findByAssignedMember_IdAndStatusInOrderByIdAsc(Long memberId, Collection<BookingStatus> statuses, Limit limit);

    @EntityGraph(attributePaths = {"garage", "vehicle.vehicleType", "faultType", "assignedMember.garage"}, type = EntityGraph.EntityGraphType.LOAD)
    List<Booking> findByAssignedMember_IdAndStatusInAndIdLessThanOrderByIdDesc(Long memberId, Collection<BookingStatus> statuses, Long before, Limit limit);

    // ---- totals (see BookingSummary): [status, count, total price] ----

    @Query("select b.status, count(b), coalesce(sum(b.quotedPrice), 0) from Booking b where b.userId = :userId group by b.status")
    List<Object[]> summaryOfCustomer(@Param("userId") Long userId);

    @Query("select b.status, count(b), coalesce(sum(b.quotedPrice), 0) from Booking b where b.garage.id = :garageId group by b.status")
    List<Object[]> summaryOfGarage(@Param("garageId") Long garageId);

    @Query("select b.status, count(b), coalesce(sum(b.quotedPrice), 0) from Booking b where b.assignedMember.id = :memberId group by b.status")
    List<Object[]> summaryOfTechnician(@Param("memberId") Long memberId);

    // ---- platform admin ----

    /** [status, count] */
    @Query("select b.status, count(b) from Booking b group by b.status")
    List<Object[]> countByStatusGrouped();

    /** [garage id, status, count] */
    @Query("select b.garage.id, b.status, count(b) from Booking b where b.garage.id in :garageIds group by b.garage.id, b.status")
    List<Object[]> countByGarageAndStatus(@Param("garageIds") Collection<Long> garageIds);

    @Query("select coalesce(sum(b.quotedPrice), 0) from Booking b where b.status in :statuses")
    Double sumQuotedPrice(@Param("statuses") Collection<BookingStatus> statuses);

    @Query("select coalesce(sum(b.quotedPrice), 0) from Booking b where b.status in :statuses and b.completedAt >= :since")
    Double sumQuotedPriceCompletedSince(@Param("statuses") Collection<BookingStatus> statuses, @Param("since") LocalDateTime since);

    @Query("select avg(b.rating) from Booking b where b.rating is not null")
    Double averageRating();

    /** [day, count] */
    @Query("select cast(b.createdAt as LocalDate), count(b) from Booking b where b.createdAt >= :since group by cast(b.createdAt as LocalDate)")
    List<Object[]> countPerDaySince(@Param("since") LocalDateTime since);

    @EntityGraph(attributePaths = {"garage", "vehicle.vehicleType", "faultType", "assignedMember.garage"}, type = EntityGraph.EntityGraphType.LOAD)
    List<Booking> findByStatusInAndIdLessThanOrderByIdDesc(Collection<BookingStatus> statuses, Long before, Limit limit);

    /** Matches a booking number, customer, technician, garage or number plate. */
    @EntityGraph(attributePaths = {"garage", "vehicle.vehicleType", "faultType", "assignedMember.garage"}, type = EntityGraph.EntityGraphType.LOAD)
    @Query("select b from Booking b where b.status in :statuses and b.id < :before and (b.id = :number "
            + "or b.userId in (select u.id from User u where lower(u.username) like :q escape '!') "
            + "or b.garage.id in (select g.id from Garage g where lower(g.name) like :q escape '!') "
            + "or b.vehicle.id in (select v.id from Vehicle v where lower(v.licensePlate) like :q escape '!') "
            + "or b.assignedMember.id in (select m.id from GarageMember m join User t on t.id = m.userId where lower(t.username) like :q escape '!')) "
            + "order by b.id desc")
    List<Booking> adminSearch(@Param("statuses") Collection<BookingStatus> statuses, @Param("before") long before,
                              @Param("number") long number, @Param("q") String q, Limit limit);
}
