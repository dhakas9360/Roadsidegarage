package com.example.Garage.Repository;

import com.example.Garage.Model.Garage;
import com.example.Garage.Model.GarageMember;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface GarageMemberRepo extends JpaRepository<GarageMember, Long> {
    List<GarageMember> findByGarageAndAvailableTrueAndApprovedTrue(Garage garage);
    List<GarageMember> findByGarage_Id(Long garageId);
    Optional<GarageMember> findByUserId(Long userId);
    List<GarageMember> findByUserIdIn(Collection<Long> userIds);

    /** Which of these garages have a tow driver who would get a tow right now: online, room for a job, not out with the truck. */
    @Query("select distinct m.garage.id from GarageMember m where m.garage.id in :garageIds and m.canTow = true and m.approved = true and m.available = true "
            + "and coalesce(m.activeJobs, 0) < :maxJobs and not exists (select 1 from Booking b where b.assignedMember.id = m.id and b.tow is not null and b.status in :active)")
    List<Long> garagesWithFreeTowDriver(@Param("garageIds") Collection<Long> garageIds, @Param("active") Collection<com.example.Garage.Model.BookingStatus> active,
                                        @Param("maxJobs") int maxJobs);
    /** [garage id, number of technicians on the team] */
    @Query("select m.garage.id, count(m) from GarageMember m where m.garage.id in :garageIds and m.approved = true group by m.garage.id")
    List<Object[]> countByGarage(@Param("garageIds") Collection<Long> garageIds);
}
