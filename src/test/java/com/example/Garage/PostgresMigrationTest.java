package com.example.Garage;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import javax.sql.DataSource;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Runs the Flyway migrations on a real PostgreSQL (an embedded server started by the test; no Docker)
 * in the two situations that matter:
 *  - a brand-new database (new environment): all migrations run, Hibernate validates, the app works;
 *  - the live database as it was before Flyway (tables made by Hibernate, data in them, no Flyway
 *    history): it is baselined at version 1, only V2 onwards run, and existing accounts and bookings survive.
 */
class PostgresMigrationTest {

    private static final HttpClient HTTP = HttpClient.newHttpClient();
    /** made up per run, so the repository holds no password-like literals */
    private static final String PW = "t-" + java.util.UUID.randomUUID();

    private static ConfigurableApplicationContext startApp(EmbeddedPostgres pg) {
        return SpringApplication.run(GarageApplication.class,
                "--server.port=0",
                "--spring.datasource.url=" + pg.getJdbcUrl("postgres", "postgres"),
                "--spring.datasource.username=postgres",
                // the embedded server trusts local connections, so no password is needed (or committed)
                "--spring.datasource.password=",
                "--jwt.secret=" + java.util.UUID.randomUUID() + java.util.UUID.randomUUID(),
                "--spring.datasource.driverClassName=org.postgresql.Driver",
                "--spring.devtools.restart.enabled=false");
    }

    private static int post(ConfigurableApplicationContext app, String path, String body) throws Exception {
        String port = app.getEnvironment().getProperty("local.server.port");
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        return HTTP.send(req, HttpResponse.BodyHandlers.ofString()).statusCode();
    }

    private static List<Map<String, Object>> history(JdbcTemplate jdbc) {
        return jdbc.queryForList("select version, type, success from flyway_schema_history order by installed_rank");
    }

    @Test
    void freshDatabaseGetsTheWholeSchema() throws Exception {
        try (EmbeddedPostgres pg = EmbeddedPostgres.start()) {
            JdbcTemplate jdbc = new JdbcTemplate(pg.getPostgresDatabase());

            try (ConfigurableApplicationContext app = startApp(pg)) {
                assertThat(history(jdbc)).extracting(r -> r.get("version")).containsExactly("1", "2", "3", "4", "5");
                assertThat(history(jdbc)).allMatch(r -> Boolean.TRUE.equals(r.get("success")));

                assertThat(post(app, "/auth/register", "{\"username\":\"pgfresh\",\"email\":\"pgfresh@test.dev\","
                        + "\"password\":\"" + PW + "\",\"phone\":\"+919800000001\"}")).isEqualTo(200);
                assertThat(post(app, "/auth/login", "{\"username\":\"pgfresh\",\"password\":\"" + PW + "\"}")).isEqualTo(200);
                assertThat(jdbc.queryForObject("select count(*) from users where username='pgfresh' "
                        + "and created_at is not null and last_login_at is not null", Long.class)).isEqualTo(1);
            }

            // a restart (every deploy) applies nothing new
            try (ConfigurableApplicationContext app = startApp(pg)) {
                assertThat(history(jdbc)).hasSize(5);
            }
        }
    }

    @Test
    void existingDatabaseIsBaselinedAndKeepsItsData() throws Exception {
        try (EmbeddedPostgres pg = EmbeddedPostgres.start()) {
            DataSource ds = pg.getPostgresDatabase();
            JdbcTemplate jdbc = new JdbcTemplate(ds);

            // the live database before Flyway: Hibernate-made tables (identical to V1, verified when V1 was
            // written), the stale status CHECK constraint very old databases still had, and real rows
            try (Connection c = ds.getConnection()) {
                ScriptUtils.executeSqlScript(c, new ClassPathResource("db/migration/V1__baseline.sql"));
            }
            jdbc.execute("ALTER TABLE bookings ADD CONSTRAINT bookings_status_check CHECK (status IN "
                    + "('PENDING','UNASSIGNED','ASSIGNED','IN_PROGRESS','COMPLETED','RATED','CANCELLED'))");
            jdbc.update("insert into roles (name) values ('ROLE_USER'), ('ROLE_GARAGE_OWNER')");
            jdbc.update("insert into users (username, email, password, phone, enabled) values (?,?,?,?,true)",
                    "olduser", "old@test.dev", new BCryptPasswordEncoder().encode(PW), "+919800000002");
            jdbc.update("insert into user_roles (user_id, role_id) select u.id, r.id from users u, roles r "
                    + "where u.username='olduser' and r.name='ROLE_USER'");
            jdbc.update("insert into garages (owner_user_id, name, address, latitude, longitude, daily_capacity, rating, rating_count) "
                    + "values (1, 'Old Garage', 'Old Road', 12.9, 77.6, 5, 0, 0)");
            jdbc.update("insert into garage_members (garage_id, user_id, available) select id, 1, true from garages");
            jdbc.update("insert into bookings (user_id, garage_id, status, quoted_price, created_at) "
                    + "select 1, id, 'ASSIGNED', 450, now() from garages");

            try (ConfigurableApplicationContext app = startApp(pg)) {
                List<Map<String, Object>> history = history(jdbc);
                assertThat(history).extracting(r -> r.get("version")).containsExactly("1", "2", "3", "4", "5");
                assertThat(history.get(0).get("type")).isEqualTo("BASELINE");
                assertThat(history.get(1).get("type")).isEqualTo("SQL");
                assertThat(history.get(1).get("success")).isEqualTo(true);

                // data survived; new columns got safe values
                assertThat(jdbc.queryForObject("select count(*) from users", Long.class)).isEqualTo(1);
                assertThat(jdbc.queryForObject("select suspended from garages", Boolean.class)).isFalse();
                assertThat(jdbc.queryForObject("select approved from garage_members", Boolean.class)).as("existing team members stay").isTrue();
                assertThat(jdbc.queryForObject("select can_tow from garage_members", Boolean.class)).as("nobody drives a tow truck until the owner says so").isFalse();
                assertThat(jdbc.queryForObject("select needs_tow from bookings", Boolean.class)).isFalse();
                assertThat(jdbc.queryForObject("select count(*) from fault_types where workshop_only", Long.class)).isEqualTo(3);
                assertThat(jdbc.queryForObject("select created_at from users", Object.class)).isNull();

                // the existing account still signs in (and now has its sign-in recorded)
                assertThat(post(app, "/auth/login", "{\"username\":\"olduser\",\"password\":\"" + PW + "\"}")).isEqualTo(200);
                assertThat(jdbc.queryForObject("select last_login_at from users", Object.class)).isNotNull();

                // the stale CHECK constraint is gone, so newer statuses can be saved
                jdbc.update("update bookings set status = 'EN_ROUTE'");
                assertThat(jdbc.queryForObject("select status from bookings", String.class)).isEqualTo("EN_ROUTE");

                // the admin role exists for AdminBootstrap
                assertThat(jdbc.queryForObject("select count(*) from roles where name='ROLE_ADMIN'", Long.class)).isEqualTo(1);
            }
        }
    }
}
