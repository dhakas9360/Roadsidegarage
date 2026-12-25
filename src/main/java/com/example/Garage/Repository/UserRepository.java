package com.example.Garage.Repository;

import com.example.Garage.Model.User;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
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
    @Query("select r.name, count(u) from User u join u.roles r group by r.name")
    List<Object[]> countUsersByRole();

    /** Just what is shown next to a booking or technician; far cheaper than loading whole accounts. */
    interface Contact {
        Long getId();
        String getUsername();
        String getPhone();
    }

    @Query("select u.id as id, u.username as username, u.phone as phone from User u where u.id in :ids")
    List<Contact> findContacts(@Param("ids") Collection<Long> ids);

    /** Technicians who haven't joined a garage yet. */
    @Query("select u.id as id, u.username as username, u.phone as phone from User u join u.roles r where r.name = 'ROLE_GARAGE_MEMBER' "
            + "and not exists (select 1 from GarageMember m where m.userId = u.id) order by u.username")
    List<Contact> findTechniciansWithoutGarage(Limit limit);

    /** Admin list, newest first. enabled: which values to include; role: '' for any. */
    @Query("select u from User u where u.id < :before and u.enabled in :enabled "
            + "and (:role = '' or exists (select 1 from User x join x.roles r where x.id = u.id and r.name = :role)) "
            + "and (lower(u.username) like :q escape '!' or lower(u.email) like :q escape '!' or u.phone like :q escape '!') order by u.id desc")
    List<User> adminPage(@Param("before") long before, @Param("enabled") Collection<Boolean> enabled,
                         @Param("role") String role, @Param("q") String q, Limit limit);
}
