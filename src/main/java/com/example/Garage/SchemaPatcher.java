package com.example.Garage;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;

/**
 * Small startup fixes that Hibernate's ddl-auto=update cannot do by itself.
 *
 * Hibernate 6 creates a CHECK constraint listing the allowed values of an @Enumerated(STRING)
 * column (bookings.status) but never updates it, so on a database created before a new status was
 * added (EN_ROUTE), saving that status would fail. On PostgreSQL we drop the stale constraint; the
 * enum in the code is the source of truth. Safe to run on every start.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class SchemaPatcher implements ApplicationRunner {

    private final DataSource dataSource;

    @Override
    public void run(ApplicationArguments args) {
        String product;
        try (Connection c = dataSource.getConnection()) {
            product = c.getMetaData().getDatabaseProductName();
        } catch (Exception e) {
            log.warn("SchemaPatcher: could not detect database type, skipping", e);
            return;
        }
        if (!"PostgreSQL".equalsIgnoreCase(product)) return;
        try {
            new JdbcTemplate(dataSource).execute("ALTER TABLE bookings DROP CONSTRAINT IF EXISTS bookings_status_check");
            log.info("SchemaPatcher: ensured bookings.status accepts all BookingStatus values");
        } catch (Exception e) {
            log.warn("SchemaPatcher: could not drop bookings_status_check", e);
        }
    }
}
