package com.example.Garage.Repository;

import com.example.Garage.Model.Garage;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

@Repository
public interface GarageRepo extends JpaRepository<Garage, Long> {
    List<Garage> findByOwnerUserId(Long ownerUserId);
    List<Garage> findByOwnerUserIdIn(Collection<Long> ownerUserIds);
    long countBySuspendedTrue();

    // ---- search (GarageSearchService prepares the box, the longitude factor and the text pattern) ----

    String IN_BOX = " g.suspended = false and g.latitude between :minLat and :maxLat and g.longitude between :minLng and :maxLng ";
    String NEAREST_FIRST = " order by (g.latitude - :lat) * (g.latitude - :lat) + (g.longitude - :lng) * (g.longitude - :lng) * :shrink, g.id ";

    @Query("select g from Garage g where" + IN_BOX + NEAREST_FIRST)
    List<Garage> nearest(@Param("minLat") double minLat, @Param("maxLat") double maxLat, @Param("minLng") double minLng, @Param("maxLng") double maxLng,
                         @Param("lat") double lat, @Param("lng") double lng, @Param("shrink") double shrink, Limit limit);

    /** [garage, price] for garages that offer this fault and vehicle type */
    @Query("select g, p.price from Garage g join GarageServicePrice p on p.garage.id = g.id where" + IN_BOX
            + "and p.faultType.id = :faultTypeId and p.vehicleType.id = :vehicleTypeId and p.price is not null" + NEAREST_FIRST)
    List<Object[]> nearestWithPrice(@Param("minLat") double minLat, @Param("maxLat") double maxLat, @Param("minLng") double minLng, @Param("maxLng") double maxLng,
                                    @Param("lat") double lat, @Param("lng") double lng, @Param("shrink") double shrink,
                                    @Param("faultTypeId") Long faultTypeId, @Param("vehicleTypeId") Long vehicleTypeId, Limit limit);

    /** [garage, tow price] for garages that tow this type of vehicle and have someone who drives the truck */
    @Query("select g, p from Garage g join GarageTowPrice p on p.garage.id = g.id where" + IN_BOX
            + "and p.vehicleType.id = :vehicleTypeId "
            + "and exists (select 1 from GarageMember m where m.garage.id = g.id and m.canTow = true and m.approved = true)" + NEAREST_FIRST)
    List<Object[]> nearestWithTowTruck(@Param("minLat") double minLat, @Param("maxLat") double maxLat, @Param("minLng") double minLng, @Param("maxLng") double maxLng,
                                       @Param("lat") double lat, @Param("lng") double lng, @Param("shrink") double shrink,
                                       @Param("vehicleTypeId") Long vehicleTypeId, Limit limit);

    @Query("select g from Garage g where g.suspended = false and (lower(coalesce(g.name, '')) like :q escape '!' "
            + "or lower(coalesce(g.address, '')) like :q escape '!') order by lower(g.name), g.id")
    List<Garage> searchByName(@Param("q") String q, Limit limit);

    /** Admin list, newest first. suspended: which values to include; unpriced: only garages without any price. */
    @Query("select g from Garage g where g.id < :before and g.suspended in :suspended "
            + "and (:unpriced = false or not exists (select 1 from GarageServicePrice p where p.garage.id = g.id)) "
            + "and (lower(coalesce(g.name, '')) like :q escape '!' or lower(coalesce(g.address, '')) like :q escape '!' "
            + "or g.ownerUserId in (select u.id from User u where lower(u.username) like :q escape '!')) order by g.id desc")
    List<Garage> adminPage(@Param("before") long before, @Param("suspended") Collection<Boolean> suspended,
                           @Param("unpriced") boolean unpriced, @Param("q") String q, Limit limit);
}
