package com.example.Garage.Repository;

import com.example.Garage.Model.GarageServicePrice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface GarageServicePriceRepo extends JpaRepository<GarageServicePrice, Long> {
    List<GarageServicePrice> findByGarage_Id(Long garageId);

    /** [garage id, number of priced services] */
    @Query("select p.garage.id, count(p) from GarageServicePrice p where p.garage.id in :garageIds group by p.garage.id")
    List<Object[]> countByGarage(@Param("garageIds") Collection<Long> garageIds);

    @Query("select count(g) from Garage g where not exists (select 1 from GarageServicePrice p where p.garage.id = g.id)")
    long countGaragesWithoutPrices();

    Optional<GarageServicePrice> findByGarage_IdAndFaultType_IdAndVehicleType_Id(Long garageId, Long faultTypeId, Long vehicleTypeId);
}
