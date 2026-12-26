# Mechloo (RoadsideGarage)

A full-stack, role-based roadside assistance and garage-booking platform. Customers describe a vehicle fault, get matched to a nearby garage, and get a technician auto-assigned — end to end, with live status tracking and ratings.

**Live demo:** https://roadsidegarage.onrender.com
**Stack:** Java 21 · Spring Boot 3.5 · Spring Security (JWT) · Spring Data JPA · PostgreSQL (H2 for local dev) · Vanilla JS (htm + React) · Docker

---

## Table of contents

- [Overview](#overview)
- [Tech stack](#tech-stack)
- [Architecture](#architecture)
- [Roles & features](#roles--features)
- [REST API reference](#rest-api-reference)
- [Database schema](#database-schema)
- [Notification system](#notification-system)
- [Project structure](#project-structure)
- [Getting started](#getting-started)
- [Environment variables](#environment-variables)
- [Deployment](#deployment)
- [Known limitations](#known-limitations)

---

## Overview

Mechloo has three roles that all share one login system:

| Role | Can do |
|---|---|
| **Customer** (`ROLE_USER`) | Register vehicles, describe a fault, find/book a garage, track the job, rate it |
| **Garage Owner** (`ROLE_GARAGE_OWNER`) | Create garages, set prices, manage technicians, track bookings, view leaderboard |
| **Technician** (`ROLE_GARAGE_MEMBER`) | Join a garage, accept/complete assigned jobs, toggle availability |

The backend is a single Spring Boot service exposing a JSON REST API; the frontend is a dependency-free single-page app (no build step) served directly from Spring Boot's static resources.

---

## Tech stack

**Backend**
- Java 21, Spring Boot 3.5.9
- Spring Web (REST controllers)
- Spring Data JPA / Hibernate (ORM)
- Spring Security + JJWT (stateless JWT auth)
- Bean Validation (`spring-boot-starter-validation`)
- PostgreSQL driver (production) / H2 (local dev, in-memory)
- An OpenAI-style chat API via Spring's `RestClient` (optional AI fault suggestions; Groq by default)
- Lombok

**Frontend**
- No framework build step — ES modules loaded directly by the browser
- [`htm`](https://github.com/developit/htm) + React (via `esm.sh` CDN imports) for JSX-like templating without a compiler
- Plain CSS with custom properties (light/dark theme support)
- `fetch`-based API client with JWT bearer auth

**Infra**
- Multi-stage `Dockerfile` (Maven build → JRE runtime image)
- Deployed on Render (web service + managed Postgres)

---

## Architecture

### Request flow

```mermaid
flowchart LR
    Browser["Browser (SPA)\nhtm + React, no build step"]
    Filter["JwtFilter\n(validates Bearer token)"]
    Sec["Spring Security\nmethod-level @PreAuthorize"]
    Ctrl["Controllers\n(REST endpoints)"]
    Svc["Services\n(business logic:\nassignment, ratings,\nnotifications)"]
    Repo["Spring Data JPA\nRepositories"]
    DB[("PostgreSQL / H2")]

    Browser -- "fetch() + Bearer JWT" --> Filter
    Filter --> Sec
    Sec --> Ctrl
    Ctrl --> Svc
    Svc --> Repo
    Repo --> DB
    Ctrl -. "static resources\n(index.html, css/js)" .- Browser
```

### Layering

- **Controller** — thin HTTP layer. Validates input (`@Valid` + DTOs), delegates to services, never trusts client-supplied user IDs (always resolves the acting user from the JWT via `CurrentUserService`).
- **Service** — business logic: `BookingService` (placement/cancellation), `AssignmentService` (auto-assign best technician), `JobService` (accept/complete/rate), `NotificationService` (writes notifications), `LeaderboardService` (monthly ranking), `FaultClassificationService` (OpenAI integration).
- **Repository** — Spring Data JPA interfaces, one per entity, no custom SQL beyond derived query methods.
- **Model** — JPA entities (see [Database schema](#database-schema)).
- **DTOs** — every request/response body has a dedicated DTO class; entities are never bound directly to incoming JSON.
- **Security** — a custom `JwtFilter` runs once per request ahead of Spring Security's chain, extracts and validates the JWT, and populates the `SecurityContext`. Authorization is enforced with `@PreAuthorize("hasAuthority('ROLE_...')")` on individual endpoints (method-level security), not just URL patterns. Sessions are stateless (`SessionCreationPolicy.STATELESS`) — no server-side session state, matching the JWT model.

### Simultaneous requests (locking)

Several booking rules are "check, then write": the garage's daily limit, one active booking per vehicle, the technician job cap, a booking's status, and the rating averages. If two requests run those steps at the same moment, both checks pass before either write lands. A garage could be overbooked, a double tap could create two bookings, a technician could get too many jobs, a job could be both cancelled and completed, and ratings could overwrite each other.

`GarageLocks` prevents this with database row locks (`SELECT ... FOR UPDATE`):
- Every operation that changes a garage's bookings or technicians **locks that garage's row first**: placing, auto-dispatch, (re)assigning, cancelling, depart / arrive / complete, rating, and going online or offline. A second request for the same garage waits until the first commits, then sees its result. Different garages never wait for each other.
- Placing a booking also **locks the vehicle**, so repeated taps, even at two garages, give one booking.
- The loser gets a normal answer (409 "Slot unavailable", "already has an active booking", "Cannot cancel a booking that is COMPLETED", ...), never a corrupted counter.
- `@DynamicUpdate` on `Booking`, `Garage` and `GarageMember` makes Hibernate write only the changed columns, so a technician's frequent GPS update can't overwrite their job counter. `spring.jpa.open-in-view=false` makes each transaction read rows fresh after taking its lock.
- **When adding a new operation:** take the lock first, before reading what you're about to check. Lock at most one garage per transaction, and a vehicle only after its garage, so locks can't deadlock. The one exception is finishing a tow, which starts a booking at a second garage: `lockGaragesOfBooking` locks both, always the lower id first.

`ConcurrentBookingTest` fires these scenarios from parallel threads at the real app on a real PostgreSQL and checks the database afterwards: daily limit, double-tap, job cap, one tow per driver, tows in both directions between two garages, cancel vs. complete, duplicate and simultaneous ratings, and that every technician's job counter matches their open bookings.

### Rate limiting

`RateLimitFilter` runs right after `JwtFilter` and answers `429 Too Many Requests` (with a `Retry-After` header and a readable message) when a caller goes over a limit. Signed-in callers are counted per account, so people sharing a network don't share a limit.

| What | Limit | Counted per |
|---|---|---|
| Wrong passwords (`LoginAttemptService`) | 10, then one more try a minute; a successful login clears it | username |
| Login requests | 60 a minute | IP address |
| New accounts | 30 an hour | IP address |
| AI fault suggestions | 10 a minute | account |
| Placing bookings | 10 a minute | account |
| Everything under `/api` and `/auth` | 300 a minute | account, or IP address before sign-in |

- The numbers are the `app.rate-limit.*` settings in `application.properties`. The per-IP ones are generous because mobile networks put many customers behind one address.
- The IP address comes from `X-Forwarded-For`, which a client can fake. That can dodge the per-IP limits, but not the per-account ones.
- Someone who knows a username can use up its wrong-password tries, which makes that user wait too (about a minute per try).
- Counts are kept in the server's memory: they reset on restart, and several instances would each count separately.
- The test suite runs with limits off (`pom.xml`), and `RateLimitTest` turns them on.

### Long lists and search

- **Indexes** (`V3__indexes.sql`) cover the lookups the app does all the time. PostgreSQL doesn't index foreign keys by itself.
- **Lists come in pages.** The body stays a plain JSON array, and the `X-Has-More` header says whether there is more. Ask for the next page with `?before=<last id>` (and `?size=`, at most 200). Unlike page numbers, this doesn't skip or repeat rows when new ones arrive. On the screens, `lib/usePages.js` and `<LoadMore>` handle it.
- **Booking lists always include every active booking** on the first page, however old, plus the newest 20 finished ones. Only the finished ones are paged, so a waiting customer is never hidden behind "Show older".
- **Totals come from the `/summary` endpoints**, which count in the database, never from counting the rows on screen.
- **Nearby search** (`GarageSearchService`) lets the database pick the nearest garages inside a latitude/longitude box, then checks the exact distance. It returns at most 100.
- **One query per list, not per row:** booking queries load garage, vehicle, fault and technician together, and `BookingContactEnricher` fetches all names and phones at once. `PagingAndSearchTest` fails if a longer list starts needing more queries.

### Frontend architecture

The static frontend (`src/main/resources/static/js/`) is a small SPA with no bundler:

- `main.js` — mounts the app, applies the saved theme.
- `App.js` — hash-based router mapping paths to page components, gated by role (`PROTECTED_ROUTES`).
- `auth.js` — session state (React context), role resolution, JWT storage in `localStorage`.
- `api.js` — thin `fetch` wrapper: attaches the bearer token, normalizes errors, handles 401s (except on `/auth/*`, so login failures show the real error instead of a false "session expired").
- `pages/` — one file per screen, organized by role folder (`customer/`, `owner/`, `technician/`).
- `components/` — shared UI (`Layout`/`Alert`, `TopBar`, `BottomNav`, `Button`/`ConfirmButton`, `Icon` (inline SVG set), `StatusBadge`/`StatusTracker`, `RatingStars`, skeleton loaders).
- `lib/format.js` — shared display helpers (labels, ₹ formatting, friendly dates, maps links, visibility-aware polling).
- `css/styles.css` — token-based design system (Inter font; every colour is a CSS variable with a light and dark value).

---

## Roles & features

### 🔐 Auth & account (all roles)
- Register (choose a role), login (JWT), logout
- Profile: view/edit email, phone, nationality, residential address
- Day/night theme toggle (persisted)
- Notifications: unread badge, list, mark read/all read — pushed live over Server-Sent Events

### 🚗 Customer
- **Get help**, one question per screen: what's wrong, which vehicle (skipped with only one), where you are. Each step has its own address, so the phone's back button goes back one question
- "I'm not sure": describe the problem in free text and confirm the **AI-suggested fault type** (Groq by default)
- Location via GPS, typed address (OpenStreetMap Nominatim) or the last place used, shown by name
- **Garages on a map** with their price for this job; drag the blue dot to correct the spot, tap a price for the garage's details, **directions** (Google Maps) or booking. Looks within 50 km, then 100 km if nobody closer can do the job
- Says early when a vehicle already has an active booking, and links to tracking it
- Nearby garage search sorted by distance, with fault×vehicle-specific pricing and ratings
- Place a booking — the backend **auto-assigns the best available technician** by rating, skipping technicians already at the concurrent-job cap (`MAX_ACTIVE_JOBS_PER_TECHNICIAN`, default 3); falls back to "unassigned" if none free
- **Auto-dispatch queue** — unassigned bookings are handed out automatically (oldest first) the moment a technician is approved, comes back online, completes a job, or has a job cancelled; the owner no longer has to press "retry"
- Same-day booking allowed; past dates and a second active booking for the same vehicle are rejected
- Booking history with live status, cancel option, technician contact info
- Rate a completed job (stars + comment)
- Vehicle management (add/list vehicles)

### 🛻 Towing
For a vehicle that can't be fixed at the roadside. A tow and the repair after it are **two bookings**: the garage with the truck earns the towing money, the garage that repairs the vehicle earns the repair money (it can be the same garage).
1. The customer picks "It needs towing" on Get help, or a technician at the roadside taps **Needs towing** (that visit closes with nothing to pay). Engine, gearbox and accident jobs are *workshop jobs*: they can't be booked for the roadside, only reached by towing
2. The customer sees nearby tow trucks with their rate ("₹800 for the first 5 km, then ₹25 per km") and picks one. They can say where it should go, or leave it to the driver
3. The driver looks at the vehicle and **suggests a garage**: garages that have a price for that problem come first. They can also type a garage that isn't on Mechloo
4. The customer sees the garage, its rating, the distance and the total price, and taps **Agree** or chooses another. The garage's owner confirms it can take the vehicle; one that says no isn't offered again for this tow
5. Only then can the driver tap **It's on the truck**. The customer follows the truck on the map to the garage and gives the driver their completion code there
6. If the garage is on Mechloo, the repair booking starts there by itself, at the price that was shown

A garage appears as a tow truck once its owner has **set towing prices** (Prices tab) *and* **marked a technician as tow driver** (Team tab). Tow jobs go only to those drivers, one at a time, and a driver who is out with the truck gets no other jobs. Tows don't count towards the garage's daily limit.

### 🏠 Garage Owner
- Create garages (location, daily capacity)
- Set prices per fault-type × vehicle-type combination, and towing prices per vehicle type
- Mark who drives the tow truck, and answer "Can you take this vehicle?" when a driver wants to bring one
- **Approve or decline technicians** who ask to join, and see the team's phone numbers and workload
- View all bookings for a garage; manually assign a technician or retry auto-assignment for unassigned bookings; cancel bookings
- Monthly "Employee of the Month" leaderboard by average rating

### 🔧 Technician
- **Ask to join a garage** — search for it and send a request. Until its owner approves, the technician gets no jobs and sees no customer details; the request can be taken back
- View assigned jobs with customer contact info
- **On my way** (Assigned → En route): shares live GPS location with the customer while driving there
- **Arrived** (→ In progress), then **complete with the customer's 4-digit code** (→ Completed) — a job can't be closed without the customer confirming it
- Toggle availability (online/offline for new assignments)

### 🛡️ Platform admin
Nobody can sign up as an admin. The account is created on startup from the `ADMIN_USERNAME` / `ADMIN_PASSWORD` environment variables (see `AdminBootstrap`). The admin's screens are under `#/admin`:
- **Overview**: revenue from finished jobs (all time and last 30 days), bookings per day for the last 7 days, bookings by status, average rating, accounts by role, new sign-ups, plus a **Needs attention** list (bookings waiting for a technician, garages with no prices, suspended garages, disabled accounts)
- **Users**: search by name/email/phone, filter by role, see join date and last sign-in, and **disable / re-enable** an account. A disabled user is signed out at once (their live connection is closed and their token stops working), can't sign in, and a disabled technician is taken offline so they get no new jobs. Admins can't disable themselves.
- **Garages**: owner, technicians, prices and booking counts, and **suspend / reinstate**. A suspended garage is hidden from search and takes no new bookings (jobs already booked can still be finished), and its owner is notified.
- **Bookings**: all bookings, newest first, with customer, technician, vehicle and price, filterable by status, and **cancel** any active booking (customer, garage and technician are all notified).

---

## REST API reference

All endpoints except `/auth/**` and static assets require `Authorization: Bearer <jwt>`. Role restrictions are enforced with method-level `@PreAuthorize`.

### Auth — `/auth` *(public)*
| Method | Path | Description |
|---|---|---|
| POST | `/auth/register` | Create an account with one or more roles |
| POST | `/auth/login` | Authenticate, returns JWT + role list |

### Users — `/api/users`
| Method | Path | Role | Description |
|---|---|---|---|
| GET | `/api/users/me` | any | Current user's profile |
| PUT | `/api/users/me` | any | Update email/phone/nationality/address |

### Garages — `/api/garages`
| Method | Path | Role | Description |
|---|---|---|---|
| POST | `/api/garages` | Owner | Create a garage |
| GET | `/api/garages?q=` | any | Garages by name or address, at most 50 (technicians looking for theirs) |
| GET | `/api/garages/my` | Owner | Owner's own garages |
| GET | `/api/garages/nearby` | any | The nearest garages within `radiusKm` (at most 100); adds price when `faultTypeId` + `vehicleTypeId` given |

### Prices — `/api/garages/{garageId}/prices`
| Method | Path | Role | Description |
|---|---|---|---|
| GET | `/api/garages/{id}/prices` | any | List prices for a garage |
| POST | `/api/garages/{id}/prices` | Owner (own garage) | Set/update a fault×vehicle price |

### Towing prices — `/api/garages/{garageId}/tow-prices`
| Method | Path | Role | Description |
|---|---|---|---|
| GET | `/api/garages/{id}/tow-prices` | any | What a garage charges to tow each vehicle type |
| PUT | `/api/garages/{id}/tow-prices` | Owner (own garage) | Set/update one: `{vehicleTypeId, basePrice, includedKm, perKm}` |
| DELETE | `/api/garages/{id}/tow-prices/{vehicleTypeId}` | Owner (own garage) | Stop towing that vehicle type |

### Fault types / Vehicle types
| Method | Path | Role | Description |
|---|---|---|---|
| GET / POST | `/api/fault-types` | any / Owner | List / create fault types |
| GET / POST | `/api/vehicle-types` | any / Owner | List / create vehicle types |

### Vehicles — `/api/vehicles`
| Method | Path | Role | Description |
|---|---|---|---|
| POST | `/api/vehicles` | Customer | Register a vehicle |
| GET | `/api/vehicles/my` | Customer | List own vehicles |

### Bookings — `/api/bookings`
| Method | Path | Role | Description |
|---|---|---|---|
| POST | `/api/bookings/place` | Customer | Create a booking; triggers auto-assignment |
| GET | `/api/bookings/my?before=&size=` | Customer | Own bookings: all active ones plus finished ones in pages |
| GET | `/api/bookings/my/summary` | Customer | Totals over all own bookings |
| GET | `/api/bookings/garage/{id}?before=&size=` | Owner (own garage) | Bookings for a garage: all active ones plus finished ones in pages |
| GET | `/api/bookings/garage/{id}/summary?date=` | Owner (own garage) | Totals for a garage, and how many are booked on `date` |
| PATCH | `/api/bookings/{id}/cancel` | Customer or Owner | Cancel a booking |
| PATCH | `/api/bookings/{id}/reassign` | Owner | Retry auto-assignment for an unassigned booking |
| PATCH | `/api/bookings/{id}/assign?technicianId=` | Owner | Manually assign a specific technician |
| POST | `/api/bookings/{id}/rate` | Customer | Rate a completed job |
| GET | `/api/bookings/{id}/tracking` | Customer or Owner | Technician's live position, distance and ETA (while en route / in progress) |

### Towing — `/api/tows`
`{id}` is the tow's booking id. Accepting, completing, cancelling, rating and tracking a tow use the booking and job endpoints.

| Method | Path | Role | Description |
|---|---|---|---|
| GET | `/api/tows/nearby?lat=&lng=&vehicleTypeId=` | Customer | Garages that can tow this type of vehicle, with their rate and whether a driver is free |
| POST | `/api/tows` | Customer | Ask for a tow truck, with or without a destination |
| GET | `/api/tows/{id}/garages` | Customer or driver | Garages it could go to, those that list a price for the problem first |
| PUT | `/api/tows/{id}/destination` | Customer or driver | Choose or suggest a garage, or any other place |
| PATCH | `/api/tows/{id}/agree?proposal=` | Customer | Agree to the destination and its price |
| PATCH | `/api/tows/{id}/garage-answer?proposal=&accept=` | Owner (that garage) | Say whether the garage can take the vehicle |
| PATCH | `/api/tows/{id}/load` | Driver | The vehicle is on the truck (needs both yeses) |
| GET | `/api/tows/incoming?garageId=` | Owner (own garage) | Vehicles a driver wants to bring, or is bringing |

`proposal` is a number that goes up with every new destination, so nobody can agree to one they haven't seen.

### Jobs — `/api/jobs` *(Technician)*
| Method | Path | Description |
|---|---|---|
| GET | `/api/jobs/assigned?before=&size=` | The current technician's jobs: all active ones plus finished ones in pages |
| GET | `/api/jobs/summary` | Totals over all their jobs |
| PATCH | `/api/jobs/{id}/depart` | Assigned → En route ("on my way") |
| PATCH | `/api/jobs/{id}/accept` | Assigned / En route → In Progress ("arrived") |
| PATCH | `/api/jobs/{id}/complete` | In Progress → Completed; body `{"code":"1234"}` = the customer's completion code (5 wrong tries → a new code is issued) |
| PATCH | `/api/jobs/{id}/needs-tow` | Close a roadside visit that needs a tow truck instead, without a charge |
| PUT | `/api/jobs/location` | Report the technician's GPS position `{latitude, longitude}` |

### Garage members (technicians) — `/api/garage-members`
| Method | Path | Role | Description |
|---|---|---|---|
| POST | `/api/garage-members` | Owner | Add an existing technician account to a garage |
| POST | `/api/garage-members/join` | Technician | Ask to join a garage (`approved: false` until the owner says yes) |
| DELETE | `/api/garage-members/me` | Technician | Take back your own request |
| PATCH | `/api/garage-members/{id}/approve` | Owner (own garage) | Accept a request; they can get jobs from now on |
| DELETE | `/api/garage-members/{id}` | Owner (own garage) | Decline a request |
| PATCH | `/api/garage-members/{id}/tow-driver?canTow=` | Owner (own garage) | Whether this technician drives the tow truck |
| GET | `/api/garage-members/available-technicians` | Owner | Technicians not yet linked to any garage |
| GET | `/api/garage-members/garage/{id}` | Owner (own garage) | The team and open requests, with phone numbers |
| GET | `/api/garage-members/me` | Technician | Own technician profile |
| PATCH | `/api/garage-members/me/availability?available=` | Technician | Toggle online/offline |

### Leaderboard — `/api/garages/{garageId}/leaderboard`
| Method | Path | Description |
|---|---|---|
| GET | `/api/garages/{id}/leaderboard` | Monthly "Employee of the Month" ranking by avg rating |

### Notifications — `/api/notifications`
| Method | Path | Description |
|---|---|---|
| GET | `/api/notifications?before=&size=` | Own notifications, newest first, in pages |
| GET | `/api/notifications/unread-count` | Unread count (polled by the UI) |
| PATCH | `/api/notifications/{id}/read` | Mark one as read |
| PATCH | `/api/notifications/read-all` | Mark all as read |

### Platform admin — `/api/admin` *(Admin only)*
| Method | Path | Description |
|---|---|---|
| GET | `/api/admin/stats` | Platform numbers: users by role, garages, bookings by status, revenue, last 7 days |
| GET | `/api/admin/users?q=&role=&enabled=&before=` | Accounts, newest first, 50 at a time. Never includes password hashes |
| PATCH | `/api/admin/users/{id}/enabled` | `{"enabled": false}` blocks an account and signs it out; `true` re-enables it |
| GET | `/api/admin/garages?q=&suspended=&unpriced=&before=` | Every garage, including suspended ones, with counts, 50 at a time |
| PATCH | `/api/admin/garages/{id}/suspended` | `{"suspended": true}` hides a garage and stops new bookings; `false` reinstates it |
| GET | `/api/admin/bookings?status=&active=&q=&before=` | Bookings, newest first, 50 at a time. `q=#12` finds booking 12 |
| PATCH | `/api/admin/bookings/{id}/cancel` | Cancel an active booking on everyone's behalf |

### Live updates — `/api/stream`
| Method | Path | Description |
|---|---|---|
| GET | `/api/stream` | Server-Sent Events for the logged-in user: `booking` (a booking changed), `notification`, `location` (technician moved, with distance/ETA). The SPA reads it with `fetch()` so the JWT stays in the `Authorization` header. |

### AI — `/api/ai` *(Customer, optional — requires `AI_API_KEY`)*
| Method | Path | Description |
|---|---|---|
| POST | `/api/ai/classify-fault` | Free-text description → suggested fault type + urgency + explanation |

Only the description (up to 500 characters) goes to the AI provider, never the customer's account name, phone or location (unless they type it into the description). If the provider is off, slow, over its quota or answers nonsense, the endpoint returns 503 with a short message and the customer picks the problem from the list. `AiSuggestionTest` checks this against a fake provider, so tests need no key.

---

## Database schema

```mermaid
erDiagram
    USERS ||--o{ USER_ROLES : has
    ROLES ||--o{ USER_ROLES : "assigned to"
    USERS ||--o{ VEHICLES : owns
    USERS ||--o{ GARAGES : owns
    USERS ||--o| GARAGE_MEMBERS : "is (technician)"
    GARAGES ||--o{ GARAGE_MEMBERS : employs
    GARAGES ||--o{ GARAGE_SERVICE_PRICES : prices
    FAULT_TYPES ||--o{ GARAGE_SERVICE_PRICES : "priced for"
    VEHICLE_TYPES ||--o{ GARAGE_SERVICE_PRICES : "priced for"
    VEHICLE_TYPES ||--o{ VEHICLES : classifies
    GARAGES ||--o{ GARAGE_TOW_PRICES : "tows for"
    VEHICLE_TYPES ||--o{ GARAGE_TOW_PRICES : "priced for"
    BOOKINGS |o--o| TOWS : "is a tow"
    GARAGES ||--o{ TOWS : "destination of"
    GARAGES ||--o{ BOOKINGS : receives
    VEHICLES ||--o{ BOOKINGS : "booked for"
    FAULT_TYPES ||--o{ BOOKINGS : "fault of"
    GARAGE_MEMBERS ||--o{ BOOKINGS : "assigned to"
    USERS ||--o{ BOOKINGS : places
    USERS ||--o{ NOTIFICATIONS : receives
    BOOKINGS ||--o{ NOTIFICATIONS : "triggers (optional)"

    USERS {
        Long id PK
        string username UK
        string email UK
        string password "bcrypt hash"
        string phone
        string nationality
        string residentialAddress
        boolean enabled
    }
    ROLES {
        Long id PK
        string name UK "ROLE_USER / ROLE_GARAGE_OWNER / ROLE_GARAGE_MEMBER"
    }
    GARAGES {
        Long id PK
        Long ownerUserId FK
        string name
        string address
        double latitude
        double longitude
        int dailyCapacity
        double rating
        int ratingCount
    }
    GARAGE_MEMBERS {
        Long id PK
        Long garageId FK
        Long userId FK_UK "one technician = one garage, ever"
        double latitude
        double longitude
        boolean available
        boolean canTow "drives the tow truck"
        int activeJobs
        double rating
        int ratingCount
    }
    VEHICLES {
        Long id PK
        Long userId FK
        Long vehicleTypeId FK
        string model
        int manufactureYear
        string licensePlate
    }
    VEHICLE_TYPES {
        Long id PK
        string name UK "SEDAN / SUV / HATCHBACK / BIKE / TRUCK"
    }
    FAULT_TYPES {
        Long id PK
        string name UK "BATTERY_ISSUE / FLAT_TYRE / BRAKE_PROBLEM / ..."
        string description
        boolean workshopOnly "only fixed at a garage"
    }
    GARAGE_SERVICE_PRICES {
        Long id PK
        Long garageId FK
        Long faultTypeId FK
        Long vehicleTypeId FK
        double price
    }
    GARAGE_TOW_PRICES {
        Long id PK
        Long garageId FK
        Long vehicleTypeId FK
        double basePrice
        double includedKm
        double perKm
    }
    TOWS {
        Long id PK
        double basePrice "the rate when booked, with includedKm and perKm"
        Long dropGarageId FK "nullable"
        string dropName "with address and position"
        double km
        double price
        double repairPrice "nullable"
        int proposal
        boolean customerAgreed
        boolean garageAgreed
        datetime loadedAt
    }
    BOOKINGS {
        Long id PK
        Long towId FK_UK "nullable, set on a tow"
        Long towedByBookingId FK "nullable, the tow before this repair"
        boolean needsTow
        Long userId FK
        Long garageId FK
        Long vehicleId FK
        Long faultTypeId FK
        Long assignedMemberId FK "nullable"
        date appointmentDate
        string status "PENDING/UNASSIGNED/ASSIGNED/EN_ROUTE/IN_PROGRESS/COMPLETED/RATED/CANCELLED"
        double quotedPrice
        string serviceAddress
        double serviceLatitude
        double serviceLongitude
        int rating "1-5, nullable"
        string ratingComment
        datetime createdAt
        datetime completedAt
        datetime ratedAt
    }
    NOTIFICATIONS {
        Long id PK
        Long userId FK
        string message
        Long bookingId FK "nullable"
        boolean read
        datetime createdAt
    }
```

**Notes:**
- `USER_ROLES` is an implicit join table (`@ManyToMany` between `User` and `Role`) — a user can hold multiple roles, though the app's registration flow only assigns one.
- `garage_members.user_id` has a **unique constraint** — a technician account can belong to at most one garage, ever. A request to join is a row with `approved = false`, so a technician can only ask one garage at a time.
- `garage_service_prices` has a composite unique constraint on `(garage_id, fault_type_id, vehicle_type_id)` — one price per combination per garage.
- Also stored: `users.created_at` / `users.last_login_at` (shown to admins; empty for accounts made before V2) and `garages.suspended`.
- **The schema is managed by Flyway.** Migrations live in `src/main/resources/db/migration` and run in order on startup; Flyway records what ran in the `flyway_schema_history` table. Hibernate only *validates* (`ddl-auto=validate`): if the tables don't match the entities, the app refuses to start instead of quietly changing the database.
  - `V1__baseline.sql` is the schema exactly as Hibernate built it before Flyway (checked column by column on PostgreSQL). A database that already existed then, like the live one, is not rebuilt: Flyway marks it as version 1 (`baseline-on-migrate`) and runs only V2 onwards.
  - `V2__admin_panel.sql` adds the admin columns and drops the old `bookings_status_check` constraint (which the removed `SchemaPatcher` used to drop on every start).
  - `V3__indexes.sql` adds indexes only; no data changes.
  - `V4__technician_approval.sql` adds `garage_members.approved`; everyone already on a team stays approved.
  - `V5__towing.sql` adds towing: `garage_tow_prices`, `tows`, `tow_refusals`, and new columns on `bookings`, `garage_members` and `fault_types`. It only adds; existing rows stay as they are.
  - **To change the schema:** change the entity *and* add a new file `V6__what_changed.sql` (the next number). Never edit a migration that has already been deployed: Flyway checks their checksums and will refuse to start. Write SQL that PostgreSQL and H2 both accept, then run `./mvnw test`: `TowingFlowTest` follows a tow from the request to the repair, and tries what each side isn't allowed to do. `PostgresMigrationTest` runs every migration on a real PostgreSQL.

---

## Notification system

Notifications are written synchronously (inline, same request thread) by `NotificationService`, triggered at these points:

| Trigger | Recipient(s) |
|---|---|
| Booking placed, no technician available | Customer + garage owner |
| Technician assigned (auto, reassigned, or manual) | Customer + technician |
| Booking cancelled by the garage owner | Customer |
| Booking cancelled by the customer (already assigned) | Technician |
| Technician sets off (on the way) | Customer |
| Technician arrives and starts | Customer (includes their completion code) |
| Job marked complete | Customer (prompted to rate) |
| Job rated | Technician |
| Roadside visit ends in "needs towing" | Customer + garage owner |
| Driver suggests a garage | Customer + that garage's owner |
| That garage says yes or no | Customer + driver |
| Vehicle is on the truck | Customer + the garage it goes to |
| Booking cancelled by an admin | Customer + garage owner + technician |
| Garage suspended / reinstated by an admin | Garage owner |

Notifications and booking changes are pushed instantly over the `/api/stream` Server-Sent Events connection (sent after the database transaction commits); the UI keeps a slow 60s poll only as a fallback, and reconnects automatically if the stream drops.

---

## Project structure

```
src/main/java/com/example/Garage/
├── Controller/       REST endpoints (thin, delegates to services)
├── Dto/              Request/response bodies (never bind entities directly)
├── Model/            JPA entities
├── Repository/       Spring Data JPA interfaces
├── service/           Business logic (assignment, jobs, notifications, ratings, AI)
├── security/         JwtFilter, JwtUtils, SecurityConfig, CustomUserDetailsService
└── exception/        Custom exceptions + @ControllerAdvice global handler

src/main/resources/
├── application.properties
├── db/migration/     Flyway migrations (V1__baseline.sql, V2__admin_panel.sql, V3__indexes.sql, ...)
└── static/
    ├── index.html
    ├── css/styles.css
    └── js/
        ├── main.js, App.js, auth.js, api.js, router.js, theme.js
        ├── components/       Shared UI (Layout, TopBar, BottomNav, Button, ...)
        └── pages/
            ├── Login.js, Register.js, Profile.js, Notifications.js
            ├── customer/      GetHelp + gethelp/, TowTrucks, TowPanel, MyBookings, Vehicles, RateBooking
            ├── owner/         MyGarages, CreateGarage, GarageDetail + tabs/, IncomingTows
            └── technician/    MyJobs, DriverTow
```

---

## Getting started

**Prerequisites:** JDK 21, Maven (or use the bundled `./mvnw`)

```bash
git clone https://github.com/dhakas9360/Roadsidegarage.git
cd Roadsidegarage
./mvnw spring-boot:run
```

The app starts on `http://localhost:8080` using an **in-memory H2 database** by default — no setup needed, but all data is wiped on every restart. The H2 console is available at `/h2-console` (JDBC URL: `jdbc:h2:mem:garage`).

Register an account from the UI, or via curl:

```bash
curl -X POST http://localhost:8080/auth/register \
  -H "Content-Type: application/json" \
  -d '{"username":"cust1","email":"cust1@example.com","password":"pass123","phone":"+919876543210","roles":["ROLE_USER"]}'
```

---

## Environment variables

None are required for local dev — all fall back to safe defaults for H2. For production:

| Variable | Purpose | Default |
|---|---|---|
| `PORT` | Server port | `8080` |
| `JWT_SECRET` | Signs every login: a private random value of at least 32 characters. **Required with a real database: the app refuses to start without it**, because whoever knows it can log in as anyone | *(random on every start, in-memory H2 only)* |
| `SPRING_DATASOURCE_URL` | JDBC URL, e.g. `jdbc:postgresql://host:5432/db` | H2 in-memory |
| `SPRING_DATASOURCE_USERNAME` | DB username | `sa` |
| `SPRING_DATASOURCE_PASSWORD` | DB password | *(empty)* |
| `SPRING_DATASOURCE_DRIVER` | JDBC driver class, e.g. `org.postgresql.Driver` | `org.h2.Driver` |
| `H2_CONSOLE_ENABLED` | Set `false` in production | `true` |
| `MAX_ACTIVE_JOBS_PER_TECHNICIAN` | Concurrent jobs a technician can hold before new bookings queue | `3` |
| `AI_API_KEY` | Switches on AI fault suggestions (optional). For Groq, create one at console.groq.com | *(unset — feature off)* |
| `AI_BASE_URL` | The provider's OpenAI-style address. For OpenAI: `https://api.openai.com/v1` | `https://api.groq.com/openai/v1` |
| `AI_MODEL` | Must support strict JSON-schema answers. For OpenAI: `gpt-4o-mini` | `openai/gpt-oss-120b` |
| `AI_TIMEOUT_SECONDS` | How long to wait before giving up | `10` |
| `RATE_LIMIT_ENABLED` | Set `false` to switch off all rate limits | `true` |
| `ADMIN_USERNAME` | Platform admin account to create on startup (if that account already exists, it is given the admin role and its password is left alone) | *(unset — no admin)* |
| `ADMIN_PASSWORD` | Password for a new admin account, at least 10 characters. You can remove it after the first successful start | *(unset)* |
| `ADMIN_EMAIL` | Email for a new admin account (optional) | `<username>@admin.roadfix.invalid` |

---

## Deployment

The included `Dockerfile` is a multi-stage build (Maven build stage → slim JRE runtime) and works on any container host. Currently deployed on **Render**:

1. Web service builds from the `Dockerfile`. Libraries come from Google's copy of Maven Central (`.mvn/docker-settings.xml`), because Central refuses hosting providers' shared addresses with `429 Too Many Requests` when they download too much.
2. A managed Render **PostgreSQL** instance provides persistence (see env vars above).
3. Free-tier caveats: the web service spins down after inactivity (first request after idle takes ~50s+ to wake), and Render's free Postgres tier is time-limited (it expires after about 30 days). A free **Neon** Postgres doesn't expire; use the direct (non-pooled) connection with `jdbc:postgresql://<host>/<db>?sslmode=require`.
4. On every start Flyway brings the database up to date before the app serves requests; the logs show `Migrating schema ... to version ...` or `Schema ... is up to date`. If a migration or the schema check fails, the new deploy fails to start and Render keeps the previous version running.

---

## Known limitations

- **Fully synchronous backend** — no `@Async`, scheduled jobs, or message queues. Booking placement, technician assignment, and notification writes all happen inline in one request. The AI call is a blocking HTTP request, so a slow answer holds a server thread for up to `AI_TIMEOUT_SECONDS`.
- **Single-instance live updates** — the SSE connections are held in server memory, so running more than one app instance would need a shared message bus (e.g. Redis pub/sub) to fan events out.
- **ETA is an estimate** — straight-line distance × 1.3 at ~25 km/h, not a routing engine.
- **Tow distances are estimates** too: straight line × 1.3. The price is fixed once the customer agrees, so a longer drive costs them nothing extra.
- **No charge for a visit that ends in "needs towing"**, and no screen to enter a price after an inspection: a repair at a garage without a listed price shows "Price after inspection".
- **One admin level** — every admin can do everything in the panel; there are no finer-grained admin permissions or audit log of admin actions yet.
- Automated tests (`./mvnw test`): `EndToEndFlowTest`, `LiveTrackingFlowTest` and `AdminPanelFlowTest` drive the full HTTP API (security, validation, services, H2) across customer, owner, technician and admin flows. `SecurityGapsTest` tries what a stranger with a free account might: forging a login, listing users, getting onto a team. `PostgresMigrationTest` runs the Flyway migrations on a real embedded PostgreSQL (no Docker needed), both on an empty database and on a pre-Flyway database full of data. `ConcurrentBookingTest` checks that simultaneous requests (overbooking, double taps, job cap, cancel vs. complete, ratings) leave the data correct.
- Demo data for a running local instance: `bash scripts/seed-dev-data.sh` (local dev accounts `owner1` / `tech1` / `cust1`). `run-dev.cmd` also creates a local admin, `admin` / `devpass1234`, but only when no `SPRING_DATASOURCE_URL` is set (in-memory H2).
