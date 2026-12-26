package com.example.Garage.Repository;

import com.example.Garage.Model.GarageTowPrice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface GarageTowPriceRepo extends JpaRepository<GarageTowPrice, Long> {
    List<GarageTowPrice> findByGarage_IdOrderByVehicleType_Id(Long garageId);
    Optional<GarageTowPrice> findByGarage_IdAndVehicleType_Id(Long garageId, Long vehicleTypeId);
}
