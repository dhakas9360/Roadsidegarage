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
    List<GarageMember> findByGarageAndAvailable(Garage garage, boolean available);
    List<GarageMember> findByGarage_Id(Long garageId);
    Optional<GarageMember> findByUserId(Long userId);
    List<GarageMember> findByUserIdIn(Collection<Long> userIds);

    /** [garage id, number of technicians] */
    @Query("select m.garage.id, count(m) from GarageMember m where m.garage.id in :garageIds group by m.garage.id")
    List<Object[]> countByGarage(@Param("garageIds") Collection<Long> garageIds);
}
