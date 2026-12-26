package com.example.Garage;

import com.example.Garage.Model.FaultType;
import com.example.Garage.Model.Role;
import com.example.Garage.Model.VehicleType;
import com.example.Garage.Repository.FaultTypeRepo;
import com.example.Garage.Repository.RoleRepository;
import com.example.Garage.Repository.VehicleTypeRepo;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class DataInitializer {

    private final RoleRepository roleRepository;
    private final VehicleTypeRepo vehicleTypeRepo;
    private final FaultTypeRepo faultTypeRepo;

    @PostConstruct
    public void init() {
        seedRole("ROLE_USER");
        seedRole("ROLE_GARAGE_OWNER");
        seedRole("ROLE_GARAGE_MEMBER");
        seedRole("ROLE_ADMIN"); // platform admin; never self-assignable (see AuthController), see AdminBootstrap

        seedVehicleType("HATCHBACK");
        seedVehicleType("SEDAN");
        seedVehicleType("SUV");
        seedVehicleType("BIKE");
        seedVehicleType("TRUCK");

        seedFaultType("BATTERY_ISSUE", "Battery not holding charge or dead battery");
        seedFaultType("FLAT_TYRE", "Punctured or flat tyre");
        seedFaultType("BRAKE_PROBLEM", "Worn or unresponsive brakes");
        seedFaultType("ENGINE_OVERHEATING", "Engine running hotter than normal");
        seedFaultType("ELECTRICAL_FAULT", "Wiring, lights, or electronics malfunction");
        // only possible at a garage: the vehicle has to be towed there
        seedWorkshopJob("ENGINE_REPAIR", "Engine seized, won't run or has to be opened up");
        seedWorkshopJob("GEARBOX_PROBLEM", "Clutch or gearbox failure, gears don't engage");
        seedWorkshopJob("ACCIDENT_DAMAGE", "Crash damage to the body, wheels or steering");
    }

    private void seedRole(String name) {
        if (roleRepository.findByName(name).isEmpty()) {
            roleRepository.save(new Role(name));
        }
    }

    private void seedVehicleType(String name) {
        if (vehicleTypeRepo.findByName(name).isEmpty()) {
            vehicleTypeRepo.save(new VehicleType(name));
        }
    }

    private void seedWorkshopJob(String name, String description) {
        if (faultTypeRepo.findByName(name).isEmpty()) {
            FaultType job = new FaultType(name, description);
            job.setWorkshopOnly(true);
            faultTypeRepo.save(job);
        }
    }

    private void seedFaultType(String name, String description) {
        if (faultTypeRepo.findByName(name).isEmpty()) {
            faultTypeRepo.save(new FaultType(name, description));
        }
    }
}
