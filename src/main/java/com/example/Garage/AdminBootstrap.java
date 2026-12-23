package com.example.Garage;

import com.example.Garage.Model.Role;
import com.example.Garage.Model.User;
import com.example.Garage.Repository.RoleRepository;
import com.example.Garage.Repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/**
 * Creates the platform admin account from environment variables, because nobody can register as an
 * admin through the app:
 *
 *   ADMIN_USERNAME  (required to do anything)
 *   ADMIN_PASSWORD  (required when the account doesn't exist yet; at least 10 characters)
 *   ADMIN_EMAIL     (optional)
 *
 * If ADMIN_USERNAME names an existing account, that account is given the admin role and its password
 * is left alone. Runs on every start and changes nothing once the admin exists.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class AdminBootstrap implements ApplicationRunner {

    static final String ADMIN_ROLE = "ROLE_ADMIN";
    static final int MIN_PASSWORD_LENGTH = 10;

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final PasswordEncoder passwordEncoder;

    @Value("${app.admin.username:}")
    private String username;
    @Value("${app.admin.password:}")
    private String password;
    @Value("${app.admin.email:}")
    private String email;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        Role adminRole = roleRepository.findByName(ADMIN_ROLE).orElseGet(() -> roleRepository.save(new Role(ADMIN_ROLE)));
        String name = username == null ? "" : username.trim();
        if (name.isEmpty()) {
            if (userRepository.findByRoles_Name(ADMIN_ROLE).isEmpty()) {
                log.info("No platform admin yet. Set ADMIN_USERNAME and ADMIN_PASSWORD to create one.");
            }
            return;
        }

        User existing = userRepository.findByUsername(name).orElse(null);
        if (existing != null) {
            if (existing.getRoles().stream().noneMatch(r -> ADMIN_ROLE.equals(r.getName()))) {
                existing.getRoles().add(adminRole);
                userRepository.save(existing);
                log.info("Gave the platform admin role to existing account '{}'", name);
            }
            return;
        }

        if (password == null || password.length() < MIN_PASSWORD_LENGTH) {
            log.warn("ADMIN_USERNAME is set but ADMIN_PASSWORD is missing or shorter than {} characters; admin '{}' was not created",
                    MIN_PASSWORD_LENGTH, name);
            return;
        }
        String mail = email == null || email.isBlank() ? name + "@admin.roadfix.invalid" : email.trim();
        if (userRepository.existsByEmail(mail)) {
            log.warn("ADMIN_EMAIL '{}' already belongs to another account; admin '{}' was not created", mail, name);
            return;
        }

        User admin = new User();
        admin.setUsername(name);
        admin.setEmail(mail);
        admin.setPassword(passwordEncoder.encode(password));
        admin.setPhone("0000000000");
        admin.setCreatedAt(LocalDateTime.now());
        admin.getRoles().add(adminRole);
        userRepository.save(admin);
        log.info("Created platform admin account '{}'", name);
    }
}
