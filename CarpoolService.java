package com.carpool;

import com.carpool.model.*;
import com.carpool.util.Security;

import java.time.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * All business logic: registration, publishing, route matching, seat booking, settlement,
 * recurring schedules and the nightly job. Data is kept in memory (same shape as the SQL tables).
 */
public class CarpoolService {
    public static final String DEMO_OTP = "123456";

    private final AtomicLong userSeq = new AtomicLong();
    private final AtomicLong rideSeq = new AtomicLong();
    private final AtomicLong bookingSeq = new AtomicLong();
    private final AtomicLong scheduleSeq = new AtomicLong();

    private final Map<Long, User> users = new ConcurrentHashMap<>();
    private final Map<Long, Ride> rides = new ConcurrentHashMap<>();
    private final Map<Long, Booking> bookings = new ConcurrentHashMap<>();
    private final Map<Long, RecurringSchedule> schedules = new ConcurrentHashMap<>();

    /** Optional env var CARPOOL_ORG_DOMAINS=campus.edu,techpark.com limits which email domains count as verified. */
    private final Set<String> orgDomains = new HashSet<>();

    public CarpoolService() {
        String env = System.getenv("CARPOOL_ORG_DOMAINS");
        if (env != null && !env.isBlank()) {
            for (String d : env.split(",")) orgDomains.add(d.trim().toLowerCase());
        }
    }

    // ------------------------------------------------------------------ users

    public synchronized User register(String name, String phone, String email, String password,
                                      String role, String vehicleInfo) {
        if (name == null || name.isBlank()) throw ApiException.bad("name is required");
        if (password == null || password.length() < 6) throw ApiException.bad("password must be at least 6 characters");
        String r = role == null ? "" : role.trim().toUpperCase();
        if (!r.equals("DRIVER") && !r.equals("PASSENGER")) throw ApiException.bad("role must be DRIVER or PASSENGER");
        phone = blankToNull(phone);
        email = blankToNull(email);
        if (phone == null && email == null) throw ApiException.bad("Provide an organization email or a phone number");
        if (email != null) {
            email = email.toLowerCase();
            if (!email.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")) throw ApiException.bad("email is not valid");
        }
        if (r.equals("DRIVER") && (vehicleInfo == null || vehicleInfo.isBlank()))
            throw ApiException.bad("vehicle_info is required for drivers");
        for (User u : users.values()) {
            if (phone != null && phone.equals(u.phone)) throw ApiException.conflict("phone is already registered");
            if (email != null && email.equals(u.email)) throw ApiException.conflict("email is already registered");
        }
        boolean verified = false;
        if (email != null) {
            String domain = email.substring(email.indexOf('@') + 1);
            verified = orgDomains.isEmpty() || orgDomains.contains(domain);
        }
        User u = new User(userSeq.incrementAndGet(), name.trim(), phone, email,
                Security.hashPassword(password), r, blankToNull(vehicleInfo), verified);
        users.put(u.id, u);
        return u;
    }

    public User login(String identifier, String password) {
        if (identifier == null || password == null) throw ApiException.bad("email_or_phone and password are required");
        String id = identifier.trim().toLowerCase();
        for (User u : users.values()) {
            boolean match = id.equals(u.email) || id.equals(u.phone);
            if (match && Security.verifyPassword(password, u.passwordHash)) return u;
        }
        throw ApiException.unauthorized("Wrong email/phone or password");
    }

    /** Demo phone verification. Replace with a real SMS OTP provider in production. */
    public void verifyPhone(User u, String otp) {
        if (!DEMO_OTP.equals(otp)) throw ApiException.bad("Wrong OTP");
        u.verified = true;
    }

    public User getUser(long id) {
        User u = users.get(id);
        if (u == null) throw ApiException.unauthorized("User no longer exists");
        return u;
    }

    private void requireVerified(User u) {
        if (!u.verified) throw ApiException.forbidden("Account not verified. Use an organization email or POST /api/auth/verify");
    }

    private void requireRole(User u, String role) {
        if (!u.role.equals(role)) throw ApiException.forbidden("Only a " + role + " can do this");
        requireVerified(u);
    }

    // ------------------------------------------------------------------ rides

    public Ride publishRide(User driver, String origin, String destination, List<String> waypoints,
                            LocalDateTime departure, int seats, double price) {
        requireRole(driver, "DRIVER");
        Ride r = buildRide(driver.id, origin, destination, waypoints, departure, seats, price, null);
        if (departure.isBefore(LocalDateTime.now())) throw ApiException.bad("departure_time must be in the future");
        rides.put(r.id, r);
        return r;
    }

    private Ride buildRide(long driverId, String origin, String destination, List<String> waypoints,
                           LocalDateTime departure, int seats, double price, Long scheduleId) {
        if (origin == null || origin.isBlank() || destination == null || destination.isBlank())
            throw ApiException.bad("origin and destination are required");
        if (origin.trim().equalsIgnoreCase(destination.trim()))
            throw ApiException.bad("origin and destination must be different");
        if (seats < 1 || seats > 8) throw ApiException.bad("total_seats must be between 1 and 8");
        if (price < 0) throw ApiException.bad("price_per_seat cannot be negative");
        List<String> wp = new ArrayList<>();
        for (String w : waypoints) if (w != null && !w.isBlank()) wp.add(w.trim());
        return new Ride(rideSeq.incrementAndGet(), driverId, origin.trim(), destination.trim(), wp,
                departure, seats, price, scheduleId);
    }

    public Ride getRide(long id) {
        Ride r = rides.get(id);
        if (r == null) throw ApiException.notFound("Ride " + id + " not found");
        return r;
    }

    /**
     * Smart matching. A ride matches when the passenger's origin appears on the driver's route
     * BEFORE the passenger's destination (so direction matters) and departure is inside the window.
     * If time is null, the whole day is searched.
     */
    public List<Map<String, Object>> search(String origin, String destination, LocalDate date,
                                            LocalTime time, int windowMinutes) {
        if (origin == null || origin.isBlank() || destination == null || destination.isBlank())
            throw ApiException.bad("origin and destination are required");
        if (windowMinutes < 0 || windowMinutes > 360) throw ApiException.bad("time_window must be 0-360 minutes");
        LocalDateTime from, to, target = null;
        if (time == null) {
            from = date.atStartOfDay();
            to = date.plusDays(1).atStartOfDay().minusMinutes(1);
        } else {
            target = LocalDateTime.of(date, time);
            from = target.minusMinutes(windowMinutes);
            to = target.plusMinutes(windowMinutes);
        }
        LocalDateTime now = LocalDateTime.now();

        record Hit(Ride ride, int pickupIdx, int dropIdx) {}
        List<Hit> hits = new ArrayList<>();
        for (Ride r : rides.values()) {
            if (!r.status.equals("OPEN") || r.availableSeats <= 0) continue;
            if (r.departureTime.isBefore(now)) continue;
            if (r.departureTime.isBefore(from) || r.departureTime.isAfter(to)) continue;
            int[] ij = matchRoute(r.route(), origin, destination);
            if (ij != null) hits.add(new Hit(r, ij[0], ij[1]));
        }
        final LocalDateTime tgt = target;
        hits.sort(Comparator.comparingLong((Hit h) ->
                tgt == null ? 0 : Math.abs(Duration.between(tgt, h.ride().departureTime).toMinutes()))
                .thenComparing(h -> h.ride().departureTime));

        List<Map<String, Object>> out = new ArrayList<>();
        for (Hit h : hits) {
            List<String> route = h.ride().route();
            Map<String, Object> m = rideView(h.ride());
            boolean exact = h.pickupIdx() == 0 && h.dropIdx() == route.size() - 1;
            m.put("match_type", exact ? "EXACT" : "ALONG_ROUTE");
            m.put("pickup_stop", route.get(h.pickupIdx()));
            m.put("drop_stop", route.get(h.dropIdx()));
            if (tgt != null) m.put("minutes_from_requested_time", Duration.between(tgt, h.ride().departureTime).toMinutes());
            out.add(m);
        }
        return out;
    }

    static int[] matchRoute(List<String> route, String origin, String destination) {
        String o = origin.trim().toLowerCase();
        String d = destination.trim().toLowerCase();
        for (int i = 0; i < route.size(); i++) {
            if (!stopMatches(route.get(i), o)) continue;
            for (int j = i + 1; j < route.size(); j++) {
                if (stopMatches(route.get(j), d)) return new int[]{i, j};
            }
        }
        return null;
    }

    private static boolean stopMatches(String stop, String query) {
        String s = stop.toLowerCase();
        return !query.isEmpty() && (s.equals(query) || s.contains(query) || query.contains(s));
    }

    private static boolean onRoute(List<String> route, String point) {
        String p = point.trim().toLowerCase();
        for (String stop : route) if (stopMatches(stop, p)) return true;
        return false;
    }

    public List<Map<String, Object>> myRides(User driver) {
        List<Ride> list = new ArrayList<>();
        for (Ride r : rides.values()) if (r.driverId == driver.id) list.add(r);
        list.sort(Comparator.comparing((Ride r) -> r.departureTime));
        List<Map<String, Object>> out = new ArrayList<>();
        for (Ride r : list) out.add(rideView(r));
        return out;
    }

    // --------------------------------------------------------------- bookings

    /** Passenger asks for a seat. Seats are NOT taken yet - that happens when the driver approves. */
    public Booking book(User passenger, long rideId, String pickup, int seats) {
        requireRole(passenger, "PASSENGER");
        if (seats < 1) throw ApiException.bad("seats must be at least 1");
        Ride r = getRide(rideId);
        r.lock.lock();
        try {
            if (!r.status.equals("OPEN")) throw ApiException.conflict("Ride is " + r.status + " and not accepting requests");
            if (r.availableSeats < seats)
                throw ApiException.conflict("Only " + r.availableSeats + " seat(s) left on this ride");
            for (Booking b : bookings.values()) {
                if (b.rideId == rideId && b.passengerId == passenger.id
                        && (b.status.equals("PENDING") || b.status.equals("APPROVED")))
                    throw ApiException.conflict("You already have an active request for this ride");
            }
            String pick = (pickup == null || pickup.isBlank()) ? r.origin : pickup.trim();
            if (!onRoute(r.route(), pick))
                throw ApiException.bad("pickup_point must be one of the stops on this ride: " + r.route());
            Booking b = new Booking(bookingSeq.incrementAndGet(), rideId, passenger.id, pick, seats);
            bookings.put(b.id, b);
            return b;
        } finally {
            r.lock.unlock();
        }
    }

    /**
     * Driver APPROVES/REJECTS, passenger CANCELS. Everything happens while holding the ride's lock, so the
     * "check seats then decrement" step is atomic - two approvals can never take the last seat together.
     * (In SQL this is: UPDATE rides SET available_seats = available_seats - ? WHERE id = ? AND available_seats >= ?)
     */
    public Booking updateBookingStatus(User actor, long bookingId, String newStatus) {
        String s = newStatus == null ? "" : newStatus.trim().toUpperCase();
        Booking b = getBooking(bookingId);
        Ride r = getRide(b.rideId);
        r.lock.lock();
        try {
            switch (s) {
                case "APPROVED", "REJECTED" -> {
                    if (r.driverId != actor.id) throw ApiException.forbidden("Only the driver of this ride can approve or reject");
                    if (!b.status.equals("PENDING")) throw ApiException.conflict("Booking is already " + b.status);
                    if (!r.status.equals("OPEN")) throw ApiException.conflict("Ride is " + r.status);
                    if (s.equals("APPROVED")) {
                        if (r.availableSeats < b.seatsBooked)
                            throw ApiException.conflict("Not enough seats left (" + r.availableSeats + " available)");
                        r.availableSeats -= b.seatsBooked;
                        if (r.availableSeats == 0) r.status = "FULL";
                    }
                    b.status = s;
                }
                case "CANCELLED" -> {
                    if (b.passengerId != actor.id) throw ApiException.forbidden("Only the passenger can cancel their booking");
                    if (!b.status.equals("PENDING") && !b.status.equals("APPROVED"))
                        throw ApiException.conflict("Booking is already " + b.status);
                    if (r.status.equals("COMPLETED") || r.status.equals("EXPIRED"))
                        throw ApiException.conflict("Ride is already " + r.status);
                    if (b.status.equals("APPROVED")) {
                        r.availableSeats += b.seatsBooked;
                        if (r.status.equals("FULL")) r.status = "OPEN";
                    }
                    b.status = "CANCELLED";
                }
                default -> throw ApiException.bad("status must be APPROVED, REJECTED or CANCELLED");
            }
            return b;
        } finally {
            r.lock.unlock();
        }
    }

    public Booking getBooking(long id) {
        Booking b = bookings.get(id);
        if (b == null) throw ApiException.notFound("Booking " + id + " not found");
        return b;
    }

    public List<Map<String, Object>> rideBookings(User driver, long rideId) {
        Ride r = getRide(rideId);
        if (r.driverId != driver.id) throw ApiException.forbidden("Not your ride");
        List<Booking> list = new ArrayList<>();
        for (Booking b : bookings.values()) if (b.rideId == rideId) list.add(b);
        list.sort(Comparator.comparingLong(b -> b.id));
        List<Map<String, Object>> out = new ArrayList<>();
        for (Booking b : list) out.add(bookingView(b));
        return out;
    }

    public List<Map<String, Object>> myBookings(User passenger) {
        List<Booking> list = new ArrayList<>();
        for (Booking b : bookings.values()) if (b.passengerId == passenger.id) list.add(b);
        list.sort(Comparator.comparingLong(b -> b.id));
        List<Map<String, Object>> out = new ArrayList<>();
        for (Booking b : list) out.add(bookingView(b));
        return out;
    }

    // ------------------------------------------------------------- settlement

    /**
     * Driver finishes the trip. If totalTripCost is given (e.g. fuel + toll), it is split equally between
     * every occupied seat plus the driver. Otherwise each passenger pays seats x price_per_seat.
     */
    public Ride complete(User driver, long rideId, Double totalTripCost) {
        Ride r = getRide(rideId);
        if (r.driverId != driver.id) throw ApiException.forbidden("Only the driver can complete this ride");
        if (totalTripCost != null && totalTripCost < 0) throw ApiException.bad("total_trip_cost cannot be negative");
        r.lock.lock();
        try {
            if (!r.status.equals("OPEN") && !r.status.equals("FULL"))
                throw ApiException.conflict("Ride is already " + r.status);
            List<Booking> approved = new ArrayList<>();
            int seatsTaken = 0;
            for (Booking b : bookings.values()) {
                if (b.rideId != r.id) continue;
                if (b.status.equals("APPROVED")) {
                    approved.add(b);
                    seatsTaken += b.seatsBooked;
                } else if (b.status.equals("PENDING")) {
                    b.status = "REJECTED";
                }
            }
            approved.sort(Comparator.comparingLong(x -> x.id));
            double perHead = totalTripCost == null ? 0 : round2(totalTripCost / (seatsTaken + 1));
            double total = 0;
            List<Map<String, Object>> lines = new ArrayList<>();
            for (Booking b : approved) {
                double amount = totalTripCost == null
                        ? round2(b.seatsBooked * r.pricePerSeat)
                        : round2(perHead * b.seatsBooked);
                total += amount;
                User p = users.get(b.passengerId);
                Map<String, Object> line = new LinkedHashMap<>();
                line.put("booking_id", b.id);
                line.put("passenger_name", p == null ? null : p.name);
                line.put("pickup_point", b.pickupPoint);
                line.put("seats", b.seatsBooked);
                line.put("amount_due", amount);
                lines.add(line);
            }
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("split_mode", totalTripCost == null ? "PER_SEAT_PRICE" : "EQUAL_SPLIT_INCLUDING_DRIVER");
            if (totalTripCost != null) {
                s.put("total_trip_cost", totalTripCost);
                s.put("fare_per_person", perHead);
            }
            s.put("total_collected_by_driver", round2(total));
            s.put("pay_to_upi_or_cash", driver.phone != null ? driver.phone : driver.email);
            s.put("payments", lines);
            r.settlement = s;
            r.status = "COMPLETED";
            return r;
        } finally {
            r.lock.unlock();
        }
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    // -------------------------------------------------------------- recurring

    public RecurringSchedule createRecurring(User driver, List<String> days, LocalTime time, String origin,
                                             String destination, List<String> waypoints, int seats, double price) {
        requireRole(driver, "DRIVER");
        if (days.isEmpty()) throw ApiException.bad("days_of_week is required, e.g. [\"MON\",\"TUE\"]");
        Set<DayOfWeek> set = EnumSet.noneOf(DayOfWeek.class);
        for (String d : days) {
            String k = d == null ? "" : d.trim().toUpperCase();
            DayOfWeek found = null;
            if (k.length() >= 3) {
                for (DayOfWeek dw : DayOfWeek.values()) if (dw.name().startsWith(k.substring(0, 3))) found = dw;
            }
            if (found == null) throw ApiException.bad("Unknown day '" + d + "' (use MON, TUE, WED, THU, FRI, SAT, SUN)");
            set.add(found);
        }
        // validate route/seats/price by building a throwaway ride
        buildRide(driver.id, origin, destination, waypoints, LocalDateTime.now(), seats, price, null);
        RecurringSchedule rs = new RecurringSchedule(scheduleSeq.incrementAndGet(), driver.id, set, time,
                origin.trim(), destination.trim(), waypoints, seats, price);
        schedules.put(rs.id, rs);
        return rs;
    }

    public List<Map<String, Object>> mySchedules(User driver) {
        List<RecurringSchedule> list = new ArrayList<>();
        for (RecurringSchedule s : schedules.values()) if (s.driverId == driver.id) list.add(s);
        list.sort(Comparator.comparingLong(s -> s.id));
        List<Map<String, Object>> out = new ArrayList<>();
        for (RecurringSchedule s : list) out.add(s.toMap());
        return out;
    }

    // ------------------------------------------------------------ nightly job

    /** Creates rides for the given date from all active recurring schedules (once per schedule per date). */
    public synchronized int generateRidesFor(LocalDate date) {
        int count = 0;
        for (RecurringSchedule s : schedules.values()) {
            if (!s.active || !s.daysOfWeek.contains(date.getDayOfWeek())) continue;
            LocalDateTime dep = LocalDateTime.of(date, s.departureTime);
            if (dep.isBefore(LocalDateTime.now())) continue;
            if (!s.generatedDates.add(date)) continue;
            Ride r = buildRide(s.driverId, s.origin, s.destination, s.waypoints, dep, s.totalSeats, s.pricePerSeat, s.id);
            rides.put(r.id, r);
            count++;
        }
        return count;
    }

    /** Marks rides whose departure time has passed (and were never completed) as EXPIRED. */
    public int expirePastRides() {
        LocalDateTime now = LocalDateTime.now();
        int count = 0;
        for (Ride r : rides.values()) {
            r.lock.lock();
            try {
                boolean live = r.status.equals("OPEN") || r.status.equals("FULL");
                if (live && r.departureTime.isBefore(now)) {
                    r.status = "EXPIRED";
                    count++;
                    for (Booking b : bookings.values()) {
                        if (b.rideId == r.id && b.status.equals("PENDING")) b.status = "CANCELLED";
                    }
                }
            } finally {
                r.lock.unlock();
            }
        }
        return count;
    }

    public Map<String, Object> runNightlyJob() {
        int expired = expirePastRides();
        LocalDate tomorrow = LocalDate.now().plusDays(1);
        int generated = generateRidesFor(tomorrow);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("expired_rides", expired);
        m.put("generated_rides", generated);
        m.put("generated_for_date", tomorrow.toString());
        return m;
    }

    // ------------------------------------------------------------------ views

    public Map<String, Object> rideView(Ride r) {
        Map<String, Object> m = r.toMap();
        User d = users.get(r.driverId);
        if (d != null) {
            Map<String, Object> dm = new LinkedHashMap<>();
            dm.put("id", d.id);
            dm.put("name", d.name);
            dm.put("vehicle_info", d.vehicleInfo);
            m.put("driver", dm);
        }
        return m;
    }

    public Map<String, Object> bookingView(Booking b) {
        Map<String, Object> m = b.toMap();
        User p = users.get(b.passengerId);
        if (p != null) m.put("passenger_name", p.name);
        Ride r = rides.get(b.rideId);
        if (r != null) {
            m.put("ride_origin", r.origin);
            m.put("ride_destination", r.destination);
            m.put("ride_departure_time", r.departureTime.toString());
            m.put("ride_status", r.status);
        }
        return m;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
