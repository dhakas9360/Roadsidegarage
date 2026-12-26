package com.example.Garage;

import com.example.Garage.Dto.NearbyGarageResponse;
import com.example.Garage.Model.*;
import com.example.Garage.Repository.*;
import com.example.Garage.service.GarageSearchService;
import com.example.Garage.service.GeoUtils;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** Long lists come in pages without losing, repeating or hiding anything, and the database-side search finds the same garages as checking every one. */
@SpringBootTest(properties = {
        "app.admin.username=pageadmin", "app.admin.password=" + PagingAndSearchTest.PW,
        "spring.jpa.properties.hibernate.generate_statistics=true",
        "spring.datasource.url=jdbc:h2:mem:paging;DB_CLOSE_DELAY=-1"}) // its own database: counts are exact
@AutoConfigureMockMvc
class PagingAndSearchTest {

    static final String PW = "local-test-only";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired UserRepository users;
    @Autowired GarageRepo garages;
    @Autowired GarageMemberRepo members;
    @Autowired GarageServicePriceRepo prices;
    @Autowired BookingRepo bookings;
    @Autowired NotificationRepo notifications;
    @Autowired VehicleRepo vehicles;
    @Autowired VehicleTypeRepo vehicleTypes;
    @Autowired FaultTypeRepo faultTypes;
    @Autowired GarageSearchService search;
    @Autowired EntityManagerFactory emf;

    private record Page(List<JsonNode> items, boolean hasMore) {
        List<Long> ids() { return items.stream().map(n -> n.get("id").asLong()).toList(); }
    }

    private MockHttpServletResponse call(MockHttpServletRequestBuilder req, String token, Object body) throws Exception {
        if (token != null) req.header("Authorization", "Bearer " + token);
        if (body != null) req.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        return mvc.perform(req).andReturn().getResponse();
    }

    private Page page(String path, String token) throws Exception {
        MockHttpServletResponse r = call(get(java.net.URI.create(path)), token, null); // a URI is taken as is, a String would be encoded again
        assertThat(r.getStatus()).as(path + " " + r.getContentAsString()).isEqualTo(200);
        List<JsonNode> items = new ArrayList<>();
        json.readTree(r.getContentAsString()).forEach(items::add);
        return new Page(items, Boolean.parseBoolean(r.getHeader("X-Has-More")));
    }

    private JsonNode read(String path, String token) throws Exception {
        return json.readTree(call(get(path), token, null).getContentAsString());
    }

    private String login(String name) throws Exception {
        return json.readTree(call(post("/auth/login"), null, Map.of("username", name, "password", PW)).getContentAsString()).get("token").asText();
    }

    /** [username, token] */
    private String[] account(String role) throws Exception {
        String name = "pg" + UUID.randomUUID().toString().substring(0, 8);
        assertThat(call(post("/auth/register"), null, Map.of("username", name, "email", name + "@test.dev", "password", PW,
                "phone", "+919811116666", "roles", new String[]{role})).getStatus()).isEqualTo(200);
        return new String[]{name, login(name)};
    }

    private Garage garage(Long ownerId, String name, double lat, double lng) {
        Garage g = new Garage();
        g.setOwnerUserId(ownerId);
        g.setName(name);
        g.setAddress("Test road");
        g.setLatitude(lat);
        g.setLongitude(lng);
        g.setDailyCapacity(100);
        return garages.save(g);
    }

    /** Owner, garage with one technician, and a customer with bookings in the given statuses, oldest first. */
    private class Shop {
        final String[] owner = account("ROLE_GARAGE_OWNER"), tech = account("ROLE_GARAGE_MEMBER"), customer = account("ROLE_USER");
        final Garage garage = garage(users.findByUsername(owner[0]).orElseThrow().getId(), "Shop " + UUID.randomUUID(), 10, 10);
        final List<Booking> all = new ArrayList<>();
        final GarageMember member;
        final Vehicle vehicle = new Vehicle();

        Shop(BookingStatus... statuses) throws Exception {
            assertThat(call(post("/api/garage-members/join"), tech[1], Map.of("garageId", garage.getId())).getStatus()).isEqualTo(200);
            member = members.findByUserId(users.findByUsername(tech[0]).orElseThrow().getId()).orElseThrow();
            assertThat(call(patch("/api/garage-members/" + member.getId() + "/approve"), owner[1], null).getStatus()).isEqualTo(200);
            Long customerId = users.findByUsername(customer[0]).orElseThrow().getId();
            vehicle.setUserId(customerId);
            vehicle.setVehicleType(vehicleTypes.findAll().get(0));
            vehicle.setLicensePlate("RJ" + UUID.randomUUID().toString().substring(0, 6).toUpperCase());
            vehicles.save(vehicle);
            for (BookingStatus status : statuses) {
                Booking b = new Booking();
                b.setUserId(customerId);
                b.setGarage(garage);
                b.setVehicle(vehicle);
                b.setFaultType(faultTypes.findAll().get(0));
                if (status != BookingStatus.UNASSIGNED) b.setAssignedMember(member);
                b.setStatus(status);
                b.setQuotedPrice(100.0);
                b.setAppointmentDate(LocalDate.now());
                b.setCreatedAt(LocalDateTime.now());
                all.add(bookings.save(b));
            }
        }

        List<Long> idsNewestFirst(java.util.function.Predicate<Booking> keep) {
            return all.stream().filter(keep).map(Booking::getId).sorted(Comparator.reverseOrder()).toList();
        }
    }

    private static final Set<BookingStatus> ACTIVE = EnumSet.of(BookingStatus.PENDING, BookingStatus.UNASSIGNED,
            BookingStatus.ASSIGNED, BookingStatus.EN_ROUTE, BookingStatus.IN_PROGRESS);

    private static BookingStatus[] oldActiveThenFinished(int finished) {
        List<BookingStatus> s = new ArrayList<>(List.of(BookingStatus.IN_PROGRESS, BookingStatus.UNASSIGNED));
        BookingStatus[] done = {BookingStatus.COMPLETED, BookingStatus.RATED, BookingStatus.CANCELLED};
        IntStream.range(0, finished).forEach(i -> s.add(done[i % 3]));
        return s.toArray(BookingStatus[]::new);
    }

    // ------------------------------------------------------------------ booking lists

    @Test
    void customerAndOwnerSeeEveryBookingOnceAndActiveOnesFirst() throws Exception {
        Shop s = new Shop(oldActiveThenFinished(45)); // the two active ones are the OLDEST
        for (String[] who : List.of(new String[]{"/api/bookings/my", s.customer[1]}, new String[]{"/api/bookings/garage/" + s.garage.getId(), s.owner[1]})) {
            Page first = page(who[0], who[1]);
            assertThat(first.items()).hasSize(22); // 2 active + 20 finished
            assertThat(first.ids()).containsAll(s.idsNewestFirst(b -> ACTIVE.contains(b.getStatus()))).isSortedAccordingTo(Comparator.reverseOrder());
            assertThat(first.hasMore()).isTrue();

            List<Long> seen = new ArrayList<>(first.ids());
            Page p = first;
            int pages = 1;
            while (p.hasMore()) {
                long before = p.items().stream().filter(n -> !ACTIVE.contains(BookingStatus.valueOf(n.get("status").asText())))
                        .mapToLong(n -> n.get("id").asLong()).min().orElseThrow();
                p = page(who[0] + "?before=" + before, who[1]);
                seen.addAll(p.ids());
                pages++;
            }
            assertThat(pages).isEqualTo(3); // 20 + 20 + 5
            assertThat(seen).doesNotHaveDuplicates().containsExactlyInAnyOrderElementsOf(s.idsNewestFirst(b -> true));
        }
    }

    @Test
    void technicianListWorksTheSameAndIsOnlyTheirs() throws Exception {
        Shop s = new Shop(oldActiveThenFinished(25));
        Page first = page("/api/jobs/assigned", s.tech[1]);
        assertThat(first.items()).hasSize(21); // 1 active (the unassigned one isn't theirs) + 20
        assertThat(first.items().get(0).get("customerName").asText()).isEqualTo(s.customer[0]);
        assertThat(first.items().get(0).get("vehicle").get("vehicleType").get("name").asText()).isNotBlank();
        JsonNode summary = read("/api/jobs/summary", s.tech[1]);
        assertThat(summary.get("total").asInt()).isEqualTo(26);
        assertThat(summary.get("finished").asInt()).isEqualTo(17);

        Shop other = new Shop(BookingStatus.COMPLETED);
        assertThat(page("/api/jobs/assigned", other.tech[1]).ids()).isEqualTo(other.idsNewestFirst(b -> true));
        assertThat(page("/api/bookings/my?before=" + Long.MAX_VALUE, other.customer[1]).ids()).isEqualTo(other.idsNewestFirst(b -> true));
        assertThat(call(get("/api/bookings/garage/" + s.garage.getId() + "/summary"), other.owner[1], null).getStatus()).isEqualTo(403);
    }

    @Test
    void totalsCoverAllBookingsNotJustThePage() throws Exception {
        Shop s = new Shop(oldActiveThenFinished(45));
        JsonNode mine = read("/api/bookings/my/summary", s.customer[1]);
        assertThat(mine.get("total").asInt()).isEqualTo(47);
        assertThat(mine.get("active").asInt()).isEqualTo(2);
        assertThat(mine.get("cancelled").asInt()).isEqualTo(15);
        assertThat(mine.get("finishedValue").asDouble()).isEqualTo(3000.0);
        JsonNode garage = read("/api/bookings/garage/" + s.garage.getId() + "/summary?date=" + LocalDate.now(), s.owner[1]);
        assertThat(garage.get("waiting").asInt()).isEqualTo(1);
        assertThat(garage.get("today").asInt()).isEqualTo(32); // all but the cancelled ones
    }

    @Test
    void newBookingsDontShiftTheNextPage() throws Exception {
        Shop s = new Shop(oldActiveThenFinished(30));
        Page first = page("/api/bookings/garage/" + s.garage.getId() + "?size=10", s.owner[1]);
        long before = first.items().stream().filter(n -> !ACTIVE.contains(BookingStatus.valueOf(n.get("status").asText()))).mapToLong(n -> n.get("id").asLong()).min().orElseThrow();
        List<Long> expected = s.idsNewestFirst(b -> !ACTIVE.contains(b.getStatus())).stream().filter(id -> id < before).limit(10).toList();
        for (int i = 0; i < 3; i++) { // meanwhile three more finish
            Booking b = new Booking();
            b.setUserId(1L); b.setGarage(s.garage); b.setVehicle(s.vehicle); b.setFaultType(faultTypes.findAll().get(0)); b.setStatus(BookingStatus.COMPLETED);
            bookings.save(b);
        }
        assertThat(page("/api/bookings/garage/" + s.garage.getId() + "?size=10&before=" + before, s.owner[1]).ids()).isEqualTo(expected);
    }

    @Test
    void pageSizeIsLimitedAndBadValuesAreRefused() throws Exception {
        Shop s = new Shop(oldActiveThenFinished(5));
        assertThat(page("/api/bookings/my?size=0", s.customer[1]).items()).hasSize(3); // at least one finished
        assertThat(page("/api/bookings/my?size=999999", s.customer[1]).items()).hasSize(7);
        assertThat(call(get("/api/bookings/my?before=abc"), s.customer[1], null).getStatus()).isEqualTo(400);
    }

    /** The point of it all: a longer list must not mean more trips to the database. */
    @Test
    void aFullPageCostsAFixedNumberOfQueries() throws Exception {
        Shop small = new Shop(BookingStatus.IN_PROGRESS, BookingStatus.COMPLETED), big = new Shop(oldActiveThenFinished(40));
        Statistics stats = emf.unwrap(SessionFactory.class).getStatistics();
        long[] used = new long[2];
        Shop[] shops = {small, big};
        for (int i = 0; i < 2; i++) {
            stats.clear();
            page("/api/bookings/garage/" + shops[i].garage.getId(), shops[i].owner[1]);
            used[i] = stats.getPrepareStatementCount();
        }
        assertThat(used[1]).as("queries for 22 bookings vs 2").isEqualTo(used[0]).isLessThanOrEqualTo(10);
    }

    // ------------------------------------------------------------------ notifications

    @Test
    void notificationsComeInPagesAndReadAllCoversTheOnesNotShown() throws Exception {
        String[] a = account("ROLE_USER"), b = account("ROLE_USER");
        Long id = users.findByUsername(a[0]).orElseThrow().getId(), otherId = users.findByUsername(b[0]).orElseThrow().getId();
        for (int i = 0; i < 70; i++) {
            Notification n = new Notification();
            n.setUserId(i == 0 ? otherId : id);
            n.setMessage("m" + i);
            n.setCreatedAt(LocalDateTime.now());
            notifications.save(n);
        }
        Page first = page("/api/notifications", a[1]);
        assertThat(first.items()).hasSize(30);
        assertThat(first.items().get(0).get("message").asText()).isEqualTo("m69");
        Page second = page("/api/notifications?before=" + first.ids().get(29), a[1]);
        Page third = page("/api/notifications?before=" + second.ids().get(29), a[1]);
        assertThat(third.items()).hasSize(9);
        assertThat(third.hasMore()).isFalse();

        assertThat(read("/api/notifications/unread-count", a[1]).get("count").asInt()).isEqualTo(69);
        assertThat(call(patch("/api/notifications/read-all"), a[1], null).getStatus()).isEqualTo(200);
        assertThat(read("/api/notifications/unread-count", a[1]).get("count").asInt()).isZero();
        assertThat(read("/api/notifications/unread-count", b[1]).get("count").asInt()).as("someone else's").isEqualTo(1);
    }

    // ------------------------------------------------------------------ garage search

    /** The old way, as the yardstick: measure the distance to every garage. */
    private List<Long> bruteForce(double lat, double lng, double radius) {
        return garages.findAll().stream().filter(g -> !g.isSuspended())
                .filter(g -> GeoUtils.haversineKm(lat, lng, g.getLatitude(), g.getLongitude()) <= radius)
                .sorted(Comparator.comparingDouble(g -> GeoUtils.haversineKm(lat, lng, g.getLatitude(), g.getLongitude())))
                .limit(GarageSearchService.MAX_NEARBY).map(Garage::getId).toList();
    }

    private static List<Long> ids(List<NearbyGarageResponse> list) {
        return list.stream().map(r -> r.getGarage().getId()).toList();
    }

    @Test
    void nearbyFindsExactlyTheGaragesTheOldWayDid() {
        Random random = new Random(7);
        List<Garage> batch = new ArrayList<>();
        for (int i = 0; i < 3000; i++) { // all of India, plus a dense city
            Garage g = new Garage();
            boolean city = i % 5 == 0;
            g.setName("R" + i);
            g.setLatitude(city ? 27.61 + random.nextGaussian() * 0.2 : 8 + 27 * random.nextDouble());
            g.setLongitude(city ? 75.14 + random.nextGaussian() * 0.2 : 69 + 27 * random.nextDouble());
            g.setSuspended(i % 11 == 0);
            batch.add(g);
        }
        for (double[] far : new double[][]{{64.1, -21.9}, {-16.9, 179.95}, {-16.8, -179.95}, {89.7, 10}, {89.6, -170}, {0, 0.1}}) {
            Garage g = new Garage();
            g.setName("Edge");
            g.setLatitude(far[0]);
            g.setLongitude(far[1]);
            batch.add(g);
        }
        garages.saveAll(batch);

        int found = 0;
        for (int i = 0; i < 150; i++) {
            double lat = i % 3 == 0 ? 27.61 + random.nextGaussian() * 0.3 : 8 + 27 * random.nextDouble();
            double lng = i % 3 == 0 ? 75.14 + random.nextGaussian() * 0.3 : 69 + 27 * random.nextDouble();
            double radius = 1 + random.nextInt(100);
            List<Long> expected = bruteForce(lat, lng, radius);
            List<Long> actual = ids(search.nearby(lat, lng, radius, null, null));
            assertThat(actual).as("%f,%f within %f km", lat, lng, radius).hasSameSizeAs(expected);
            // when more than the maximum qualify, the furthest few may differ by a rounding of the order
            if (expected.size() < GarageSearchService.MAX_NEARBY) assertThat(actual).isEqualTo(expected);
            else assertThat(actual.subList(0, 95)).isEqualTo(expected.subList(0, 95));
            found += expected.size();
        }
        assertThat(found).as("the test really compared something").isGreaterThan(3000);

        // odd places on the globe
        for (double[] p : new double[][]{{64.1, -21.8, 20}, {-16.85, 179.99, 60}, {-16.85, -179.99, 60}, {89.8, 0, 100}, {0, 0, 50}, {27.61, 75.14, 0}, {27.61, 75.14, -5}}) {
            assertThat(new HashSet<>(ids(search.nearby(p[0], p[1], p[2], null, null)))).as(Arrays.toString(p)).isEqualTo(new HashSet<>(bruteForce(p[0], p[1], p[2])));
        }
    }

    @Test
    void nearbyWithAPriceReturnsOnlyGaragesThatOfferItAtTheirOwnPrice() {
        double lat = -40, lng = 60;
        FaultType fault = faultTypes.findAll().get(0), otherFault = faultTypes.findAll().get(1);
        VehicleType type = vehicleTypes.findAll().get(0);
        Garage near = garage(1L, "Near", lat, lng), far = garage(1L, "Far", lat + 0.1, lng), wrongFault = garage(1L, "Wrong fault", lat, lng), suspended = garage(1L, "Hidden", lat, lng);
        suspended.setSuspended(true);
        garages.save(suspended);
        garage(1L, "No prices", lat, lng);
        for (Object[] p : new Object[][]{{near, fault, 300.0}, {far, fault, 250.0}, {wrongFault, otherFault, 100.0}, {suspended, fault, 50.0}}) {
            GarageServicePrice price = new GarageServicePrice();
            price.setGarage((Garage) p[0]);
            price.setFaultType((FaultType) p[1]);
            price.setVehicleType(type);
            price.setPrice((Double) p[2]);
            prices.save(price);
        }
        List<NearbyGarageResponse> found = search.nearby(lat, lng, 50, fault.getId(), type.getId());
        assertThat(ids(found)).containsExactly(near.getId(), far.getId());
        assertThat(found).extracting(NearbyGarageResponse::getPrice).containsExactly(300.0, 250.0);
        assertThat(ids(search.nearby(lat, lng, 50, null, null))).hasSize(4);
    }

    @Test
    void techniciansFindTheirGarageByNameOrPlace() throws Exception {
        String token = account("ROLE_GARAGE_MEMBER")[1];
        for (int i = 0; i < 60; i++) garage(1L, "Zebra Motors " + i, 1, 1);
        Garage odd = garage(1L, "100% Fix_It", 1, 1);
        assertThat(page("/api/garages?q=zebra", token)).satisfies(p -> {
            assertThat(p.items()).hasSize(50);
            assertThat(p.hasMore()).isTrue();
        });
        assertThat(page("/api/garages?q=ZEBRA%20MOTORS%2059", token).items()).hasSize(1);
        // % and _ are searched as typed, not as wildcards
        assertThat(page("/api/garages?q=100%25", token).ids()).containsExactly(odd.getId());
        assertThat(page("/api/garages?q=x_i", token).ids()).containsExactly(odd.getId());
        assertThat(page("/api/garages?q=nothing-like-this", token).items()).isEmpty();
    }

    // ------------------------------------------------------------------ admin lists

    @Test
    void adminListsSearchEverythingAndPage() throws Exception {
        String admin = login("pageadmin");
        Shop s = new Shop(oldActiveThenFinished(60));

        Page first = page("/api/admin/bookings?q=" + s.customer[0], admin);
        assertThat(first.items()).hasSize(50);
        Page second = page("/api/admin/bookings?q=" + s.customer[0] + "&before=" + first.ids().get(49), admin);
        assertThat(second.items()).hasSize(12);
        assertThat(second.hasMore()).isFalse();
        assertThat(page("/api/admin/bookings?active=true&q=" + s.customer[0], admin).items()).hasSize(2);
        assertThat(page("/api/admin/bookings?status=CANCELLED&q=" + s.tech[0], admin).items()).hasSize(20);
        assertThat(page("/api/admin/bookings?q=" + s.vehicle.getLicensePlate().toLowerCase(), admin).items()).hasSize(50);
        Long oldest = s.all.get(0).getId();
        assertThat(page("/api/admin/bookings?q=%23" + oldest, admin).ids()).containsExactly(oldest); // "#12"

        assertThat(page("/api/admin/users?q=" + s.owner[0], admin).items()).singleElement()
                .satisfies(u -> assertThat(u.get("detail").asText()).contains(s.garage.getName()));
        Page users1 = page("/api/admin/users?size=2", admin);
        assertThat(users1.hasMore()).isTrue();
        assertThat(page("/api/admin/users?size=2&before=" + users1.ids().get(1), admin).ids()).doesNotContainAnyElementsOf(users1.ids());
        Long customerId = users.findByUsername(s.customer[0]).orElseThrow().getId();
        assertThat(page("/api/admin/users?enabled=false&q=" + s.customer[0], admin).items()).isEmpty();
        call(patch("/api/admin/users/" + customerId + "/enabled"), admin, Map.of("enabled", false));
        assertThat(page("/api/admin/users?enabled=false&q=" + s.customer[0], admin).ids()).containsExactly(customerId);

        String name = s.garage.getName().replace(" ", "%20");
        assertThat(page("/api/admin/garages?q=" + name, admin).items()).singleElement().satisfies(g -> {
            assertThat(g.get("totalBookings").asInt()).isEqualTo(62);
            assertThat(g.get("activeBookings").asInt()).isEqualTo(2);
            assertThat(g.get("technicians").asInt()).isEqualTo(1);
            assertThat(g.get("ownerUsername").asText()).isEqualTo(s.owner[0]);
        });
        assertThat(page("/api/admin/garages?q=" + s.owner[0] + "&unpriced=true", admin).ids()).containsExactly(s.garage.getId());
        assertThat(page("/api/admin/garages?q=" + s.owner[0] + "&suspended=true", admin).items()).isEmpty();
        assertThat(call(get("/api/admin/garages"), s.owner[1], null).getStatus()).isEqualTo(403);
    }
}
