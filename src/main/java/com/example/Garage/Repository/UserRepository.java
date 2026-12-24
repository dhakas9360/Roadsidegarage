package com.example.Garage.Repository;

import com.example.Garage.Model.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface UserRepository extends JpaRepository<User, Long> {
    Optional<User> findByUsername(String username);
    Boolean existsByUsername(String username);
    Boolean existsByEmail(String email);
    List<User> findByRoles_Name(String roleName);

    long countByEnabledFalse();
    long countByCreatedAtAfter(java.time.LocalDateTime since);

    /** [role name, number of users with it] */
    @org.springframework.data.jpa.repository.Query("select r.name, count(u) from User u join u.roles r group by r.name")
    List<Object[]> countUsersByRole();
}
