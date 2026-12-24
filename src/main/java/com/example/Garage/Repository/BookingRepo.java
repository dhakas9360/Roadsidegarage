package com.example.Garage.Repository;

import com.example.Garage.Model.Booking;
import com.example.Garage.Model.BookingStatus;
import com.example.Garage.Model.Garage;
import com.example.Garage.Model.GarageMember;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

@Repository
public interface BookingRepo extends JpaRepository<Booking, Long> {
    long countByGarageAndAppointmentDateAndStatusNot(Garage garage, java.time.LocalDate appointmentDate, BookingStatus excludedStatus);
    List<Booking> findByAssignedMember(GarageMember assignedMember);
    List<Booking> findByAssignedMemberAndStatusIn(GarageMember assignedMember, java.util.Collection<BookingStatus> statuses);
    List<Booking> findByGarage(Garage garage);
    List<Booking> findByUserId(Long userId);
    boolean existsByVehicle_IdAndStatusIn(Long vehicleId, java.util.Collection<BookingStatus> statuses);
    List<Booking> findByGarage_IdAndStatusOrderByCreatedAtAsc(Long garageId, BookingStatus status);
    List<Booking> findByGarage_IdAndStatusAndRatedAtBetween(Long garageId, BookingStatus status, LocalDateTime start, LocalDateTime end);

    // ---- platform admin dashboard ----

    /** [status, count] */
    @Query("select b.status, count(b) from Booking b group by b.status")
    List<Object[]> countByStatusGrouped();

    /** [garage id, status, count] */
    @Query("select b.garage.id, b.status, count(b) from Booking b group by b.garage.id, b.status")
    List<Object[]> countByGarageAndStatus();

    @Query("select coalesce(sum(b.quotedPrice), 0) from Booking b where b.status in :statuses")
    Double sumQuotedPrice(@Param("statuses") Collection<BookingStatus> statuses);

    @Query("select coalesce(sum(b.quotedPrice), 0) from Booking b where b.status in :statuses and b.completedAt >= :since")
    Double sumQuotedPriceCompletedSince(@Param("statuses") Collection<BookingStatus> statuses, @Param("since") LocalDateTime since);

    @Query("select avg(b.rating) from Booking b where b.rating is not null")
    Double averageRating();

    @Query("select b.createdAt from Booking b where b.createdAt >= :since")
    List<LocalDateTime> createdAtSince(@Param("since") LocalDateTime since);

    List<Booking> findTop300ByOrderByIdDesc();
    List<Booking> findTop300ByStatusOrderByIdDesc(BookingStatus status);
}
