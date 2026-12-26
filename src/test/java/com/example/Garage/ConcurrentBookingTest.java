package com.example.Garage;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntFunction;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Many requests at the same moment, against the real app on a real PostgreSQL (like production).
 * Every scenario fires its requests from separate threads released together, then checks that the
 * database still tells the truth: no garage over its daily limit, no vehicle with two active bookings,
 * no technician over the job cap, and job counters that match the bookings they count.
 */
class ConcurrentBookingTest {

    private static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PW = "t-" + UUID.randomUUID();
    private static final AtomicInteger SEQ = new AtomicInteger();

    private static EmbeddedPostgres pg;
    private static ConfigurableApplicationContext app;
    private static JdbcTemplate db;
    private static String base;
    private static long fault, vtype;

    @BeforeAll
    static void start() throws Exception {
        pg = EmbeddedPostgres.start();
        app = SpringApplication.run(GarageApplication.class,
                "--server.port=0",
                "--spring.datasource.url=" + pg.getJdbcUrl("postgres", "postgres"),
                "--spring.datasource.username=postgres",
                "--spring.datasource.password=",
                "--jwt.secret=" + UUID.randomUUID() + UUID.randomUUID(),
                "--spring.datasource.driverClassName=org.postgresql.Driver",
                "--spring.devtools.restart.enabled=false",
                "--garage.assignment.max-active-jobs=3");
        db = new JdbcTemplate(pg.getPostgresDatabase());
        base = "http://localhost:" + app.getEnvironment().getProperty("local.server.port");
        String owner = account("ROLE_GARAGE_OWNER");
        fault = call("GET", "/api/fault-types", owner, null).body().get(0).get("id").asLong();
        vtype = call("GET", "/api/vehicle-types", owner, null).body().get(0).get("id").asLong();
    }

    @AfterAll
    static void stop() throws Exception {
        if (app != null) app.close();
        if (pg != null) pg.close();
    }

    // ------------------------------------------------------------------ helpers

    record Resp(int status, JsonNode body) {}

    static Resp call(String method, String path, String token, Object body) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + path)).timeout(java.time.Duration.ofSeconds(60))
                .header("Content-Type", "application/json");
        if (token != null) b.header("Authorization", "Bearer " + token);
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        HttpResponse<String> r = HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString());
        JsonNode node = null;
        if (!r.body().isBlank()) {
            try { node = JSON.readTree(r.body()); } catch (Exception e) { node = JSON.getNodeFactory().textNode(r.body()); }
        }
        return new Resp(r.statusCode(), node);
    }

    static String account(String role) throws Exception {
        String name = "cc" + SEQ.incrementAndGet() + "_" + UUID.randomUUID().toString().substring(0, 6);
        assertThat(call("POST", "/auth/register", null, Map.of("username", name, "email", name + "@test.dev",
                "password", PW, "phone", "+919812345678", "roles", new String[]{role})).status()).isEqualTo(200);
        return call("POST", "/auth/login", null, Map.of("username", name, "password", PW)).body().get("token").asText();
    }

    /** an owner's garage with one price; returns [ownerToken, garageId] */
    static Object[] garage(int dailyCapacity) throws Exception {
        String owner = account("ROLE_GARAGE_OWNER");
        long id = call("POST", "/api/garages", owner, Map.of("name", "Busy garage " + SEQ.incrementAndGet(), "address", "Ring road",
                "latitude", 12.97, "longitude", 77.59, "dailyCapacity", dailyCapacity)).body().get("id").asLong();
        assertThat(call("POST", "/api/garages/" + id + "/prices", owner, Map.of("faultTypeId", fault, "vehicleTypeId", vtype, "price", 500)).status()).isEqualTo(200);
        return new Object[]{owner, id};
    }

    static String technician(long garageId) throws Exception {
        String tech = account("ROLE_GARAGE_MEMBER");
        assertThat(call("POST", "/api/garage-members/join", tech, Map.of("garageId", garageId)).status()).isEqualTo(200);
        db.update("update garage_members set approved = true where garage_id = ?", garageId); // approving has its own tests
        return tech;
    }

    /** a customer with one vehicle; returns [token, vehicleId] */
    static Object[] customer() throws Exception {
        String c = account("ROLE_USER");
        long v = call("POST", "/api/vehicles", c, Map.of("vehicleTypeId", vtype)).body().get("id").asLong();
        return new Object[]{c, v};
    }

    static Resp book(Object[] customer, long garageId) throws Exception {
        return call("POST", "/api/bookings/place", (String) customer[0], Map.of("garageId", garageId, "faultTypeId", fault,
                "vehicleId", customer[1], "appointmentDate", LocalDate.now().toString(), "serviceAddress", "Km 4",
                "serviceLatitude", 12.97, "serviceLongitude", 77.59));
    }

    /** Runs n tasks on n threads, all released at the same instant; returns their HTTP statuses. */
    static List<Integer> together(int n, IntFunction<Callable<Resp>> task) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(n);
        CountDownLatch ready = new CountDownLatch(n), go = new CountDownLatch(1);
        List<Future<Resp>> futures = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            Callable<Resp> c = task.apply(i);
            futures.add(pool.submit(() -> { ready.countDown(); go.await(); return c.call(); }));
        }
        ready.await();
        go.countDown();
        List<Integer> statuses = new ArrayList<>();
        for (Future<Resp> f : futures) statuses.add(f.get(120, TimeUnit.SECONDS).status());
        pool.shutdown();
        return statuses;
    }

    static long count(List<Integer> statuses, int status) {
        return statuses.stream().filter(s -> s == status).count();
    }

    /** every technician's activeJobs equals the bookings actually assigned to them and still open */
    static void assertCountersMatchBookings() {
        List<Map<String, Object>> drift = db.queryForList(
                "select m.id, m.active_jobs, (select count(*) from bookings b where b.assigned_member_id = m.id " +
                "and b.status in ('ASSIGNED','EN_ROUTE','IN_PROGRESS')) as real_jobs from garage_members m " +
                "where coalesce(m.active_jobs, 0) <> (select count(*) from bookings b where b.assigned_member_id = m.id " +
                "and b.status in ('ASSIGNED','EN_ROUTE','IN_PROGRESS'))");
        assertThat(drift).as("technicians whose job counter disagrees with their bookings").isEmpty();
    }

    // ------------------------------------------------------------------ scenarios

    @Test
    void aGarageIsNeverBookedOverItsDailyLimit() throws Exception {
        Object[] g = garage(5);
        long garageId = (long) g[1];
        List<Object[]> customers = new ArrayList<>();
        for (int i = 0; i < 20; i++) customers.add(customer());

        List<Integer> statuses = together(20, i -> () -> book(customers.get(i), garageId));

        assertThat(count(statuses, 200)).as("bookings accepted").isEqualTo(5);
        assertThat(count(statuses, 409)).as("told the garage is full").isEqualTo(15);
        assertThat(db.queryForObject("select count(*) from bookings where garage_id = ? and status <> 'CANCELLED'", Long.class, garageId))
                .isEqualTo(5);
    }

    @Test
    void oneVehicleGetsOneActiveBookingEvenWhenTappedRepeatedly() throws Exception {
        long garageA = (long) garage(50)[1];
        long garageB = (long) garage(50)[1];
        Object[] c = customer();

        // the same customer hammering "Book" for the same car, at two different garages
        List<Integer> statuses = together(10, i -> () -> book(c, i % 2 == 0 ? garageA : garageB));

        assertThat(count(statuses, 200)).as("bookings accepted").isEqualTo(1);
        assertThat(db.queryForObject("select count(*) from bookings where vehicle_id = ? and status in " +
                "('PENDING','UNASSIGNED','ASSIGNED','EN_ROUTE','IN_PROGRESS')", Long.class, c[1])).isEqualTo(1);
    }

    @Test
    void techniciansNeverGoOverTheJobCapAndCountersStayExact() throws Exception {
        long garageId = (long) garage(50)[1];
        technician(garageId);
        technician(garageId);
        List<Object[]> customers = new ArrayList<>();
        for (int i = 0; i < 20; i++) customers.add(customer());

        List<Integer> statuses = together(20, i -> () -> book(customers.get(i), garageId));

        assertThat(count(statuses, 200)).isEqualTo(20);
        // 2 technicians x cap 3 = 6 assigned, the rest wait in the queue
        assertThat(db.queryForObject("select count(*) from bookings where garage_id = ? and status = 'ASSIGNED'", Long.class, garageId)).isEqualTo(6);
        assertThat(db.queryForObject("select count(*) from bookings where garage_id = ? and status = 'UNASSIGNED'", Long.class, garageId)).isEqualTo(14);
        assertThat(db.queryForObject("select max(active_jobs) from garage_members m join garages g on g.id = m.garage_id where g.id = ?", Integer.class, garageId)).isEqualTo(3);
        assertCountersMatchBookings();
    }

    @Test
    void cancellingAndBookingAtTheSameTimeKeepsTheQueueConsistent() throws Exception {
        long garageId = (long) garage(50)[1];
        technician(garageId);
        // 3 jobs fill the technician; then 3 cancellations race 9 new bookings
        List<Object[]> first = new ArrayList<>();
        List<Long> firstBookings = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            Object[] c = customer();
            first.add(c);
            firstBookings.add(book(c, garageId).body().get("id").asLong());
        }
        List<Object[]> later = new ArrayList<>();
        for (int i = 0; i < 9; i++) later.add(customer());

        List<Integer> statuses = together(12, i -> () -> i < 3
                ? call("PATCH", "/api/bookings/" + firstBookings.get(i) + "/cancel", (String) first.get(i)[0], null)
                : book(later.get(i - 3), garageId));

        assertThat(count(statuses, 200)).isEqualTo(12);
        assertThat(db.queryForObject("select count(*) from bookings where garage_id = ? and status = 'ASSIGNED'", Long.class, garageId)).isEqualTo(3);
        assertCountersMatchBookings();
    }

    @Test
    void aJobCannotBeBothCancelledAndCompleted() throws Exception {
        long garageId = (long) garage(50)[1];
        String tech = technician(garageId);
        for (int round = 0; round < 5; round++) {
            Object[] c = customer();
            long bookingId = book(c, garageId).body().get("id").asLong();
            String code = null;
            for (JsonNode b : call("GET", "/api/bookings/my", (String) c[0], null).body()) {
                if (b.get("id").asLong() == bookingId) code = b.get("completionCode").asText();
            }
            assertThat(call("PATCH", "/api/jobs/" + bookingId + "/accept", tech, null).status()).isEqualTo(200);
            String finalCode = code;

            List<Integer> statuses = together(2, i -> () -> i == 0
                    ? call("PATCH", "/api/bookings/" + bookingId + "/cancel", (String) c[0], null)
                    : call("PATCH", "/api/jobs/" + bookingId + "/complete", tech, Map.of("code", finalCode)));

            assertThat(count(statuses, 200)).as("round %d: exactly one of cancel/complete wins %s", round, statuses).isEqualTo(1);
            assertThat(count(statuses, 409)).as("round %d: the other is told it's too late", round).isEqualTo(1);
            assertCountersMatchBookings();
        }
    }

    @Test
    void aBookingIsRatedOnceEvenIfSubmittedManyTimes() throws Exception {
        long garageId = (long) garage(50)[1];
        String tech = technician(garageId);
        Object[] c = customer();
        long bookingId = book(c, garageId).body().get("id").asLong();
        String code = null;
        for (JsonNode b : call("GET", "/api/bookings/my", (String) c[0], null).body()) {
            if (b.get("id").asLong() == bookingId) code = b.get("completionCode").asText();
        }
        call("PATCH", "/api/jobs/" + bookingId + "/accept", tech, null);
        assertThat(call("PATCH", "/api/jobs/" + bookingId + "/complete", tech, Map.of("code", code)).status()).isEqualTo(200);

        List<Integer> statuses = together(6, i -> () -> call("POST", "/api/bookings/" + bookingId + "/rate", (String) c[0], Map.of("rating", 5)));

        assertThat(count(statuses, 200)).isEqualTo(1);
        assertThat(db.queryForObject("select rating_count from garages where id = ?", Integer.class, garageId)).isEqualTo(1);
        assertThat(db.queryForObject("select rating_count from garage_members where garage_id = ?", Integer.class, garageId)).isEqualTo(1);
    }

    @Test
    void manyRatingsAtOneGarageAreAllCounted() throws Exception {
        long garageId = (long) garage(50)[1];
        List<String> techs = new ArrayList<>();
        for (int i = 0; i < 4; i++) techs.add(technician(garageId));
        // 8 finished jobs, then all 8 customers rate at the same moment
        List<Object[]> customers = new ArrayList<>();
        List<Long> bookings = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            Object[] c = customer();
            long id = book(c, garageId).body().get("id").asLong();
            customers.add(c);
            bookings.add(id);
        }
        for (int i = 0; i < 8; i++) {
            Object[] c = customers.get(i);
            long id = bookings.get(i);
            JsonNode mine = null;
            for (JsonNode b : call("GET", "/api/bookings/my", (String) c[0], null).body()) if (b.get("id").asLong() == id) mine = b;
            String techToken = null;
            for (String t : techs) {
                if (call("PATCH", "/api/jobs/" + id + "/accept", t, null).status() == 200) { techToken = t; break; }
            }
            assertThat(techToken).isNotNull();
            assertThat(call("PATCH", "/api/jobs/" + id + "/complete", techToken, Map.of("code", mine.get("completionCode").asText())).status()).isEqualTo(200);
        }

        List<Integer> statuses = together(8, i -> () -> call("POST", "/api/bookings/" + bookings.get(i) + "/rate",
                (String) customers.get(i)[0], Map.of("rating", 4)));

        assertThat(count(statuses, 200)).isEqualTo(8);
        assertThat(db.queryForObject("select rating_count from garages where id = ?", Integer.class, garageId)).isEqualTo(8);
        assertThat(db.queryForObject("select sum(rating_count) from garage_members where garage_id = ?", Integer.class, garageId)).isEqualTo(8);
        assertThat(db.queryForObject("select rating from garages where id = ?", Double.class, garageId)).isEqualTo(4.0);
    }

    /** Two garages whose trucks bring a vehicle to each other, finished at the same moment: both need both garages. */
    @Test
    void finishingTowsInBothDirectionsAtOnceDoesNotDeadlock() throws Exception {
        Object[] a = towGarage(), b = towGarage();
        List<Object[]> tows = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            tows.add(loadedTow(a, b));
            tows.add(loadedTow(b, a));
        }

        List<Integer> statuses = together(tows.size(), i -> () -> call("PATCH", "/api/jobs/" + tows.get(i)[1] + "/complete",
                (String) tows.get(i)[0], Map.of("code", tows.get(i)[2])));

        assertThat(statuses).as("every tow finished").containsOnly(200);
        assertThat(db.queryForObject("select count(*) from bookings where garage_id in (?, ?) and towed_by_booking_id is not null", Long.class, a[1], b[1]))
                .as("one repair per tow").isEqualTo(10);
        assertCountersMatchBookings();
    }

    @Test
    void oneTowDriverNeverGetsTwoTowsAtOnce() throws Exception {
        Object[] g = towGarage();
        towDriver((long) g[1]);
        List<Object[]> customers = new ArrayList<>();
        for (int i = 0; i < 10; i++) customers.add(customer());
        List<Integer> statuses = together(10, i -> () -> tow(customers.get(i), (long) g[1]));
        assertThat(count(statuses, 200)).isEqualTo(10);
        assertThat(db.queryForObject("select count(*) from bookings where garage_id = ? and status = 'ASSIGNED'", Long.class, g[1])).isEqualTo(1);
        assertCountersMatchBookings();
    }

    static Object[] towGarage() throws Exception {
        Object[] g = garage(50);
        assertThat(call("PUT", "/api/garages/" + g[1] + "/tow-prices", (String) g[0], Map.of("vehicleTypeId", vtype, "basePrice", 800, "includedKm", 5, "perKm", 20)).status()).isEqualTo(200);
        return g;
    }

    static String towDriver(long garageId) throws Exception {
        String t = technician(garageId);
        db.update("update garage_members set can_tow = true where garage_id = ?", garageId);
        return t;
    }

    static Resp tow(Object[] customer, long garageId) throws Exception {
        return call("POST", "/api/tows", (String) customer[0], Map.of("garageId", garageId, "vehicleId", customer[1], "appointmentDate", LocalDate.now().toString(),
                "serviceAddress", "Km 4", "serviceLatitude", 12.97, "serviceLongitude", 77.59));
    }

    /** A new driver at `from` with a vehicle for `to` on the truck; returns [driver token, booking id, completion code]. */
    static Object[] loadedTow(Object[] from, Object[] to) throws Exception {
        String driver = towDriver((long) from[1]);
        Object[] c = customer();
        long id = tow(c, (long) from[1]).body().get("id").asLong();
        assertThat(call("PATCH", "/api/jobs/" + id + "/accept", driver, null).status()).isEqualTo(200);
        assertThat(call("PUT", "/api/tows/" + id + "/destination", (String) c[0], Map.of("garageId", to[1])).status()).isEqualTo(200);
        assertThat(call("PATCH", "/api/tows/" + id + "/garage-answer?accept=true&proposal=1", (String) to[0], null).status()).isEqualTo(204);
        assertThat(call("PATCH", "/api/tows/" + id + "/load", driver, null).status()).isEqualTo(200);
        String code = db.queryForObject("select completion_otp from bookings where id = ?", String.class, id);
        return new Object[]{driver, id, code};
    }
}
