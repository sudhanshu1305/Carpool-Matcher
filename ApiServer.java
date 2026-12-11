package com.carpool;

import com.carpool.model.*;
import com.carpool.util.Json;
import com.carpool.util.Security;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.concurrent.Executors;

/** REST layer on top of the JDK's built-in HttpServer. */
public class ApiServer {
    private record Response(int status, Object body) {}

    private final CarpoolService svc;
    private HttpServer server;

    public ApiServer(CarpoolService svc) {
        this.svc = svc;
    }

    public void start(int port) throws IOException {
        server = HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/", this::handle);
        server.setExecutor(Executors.newFixedThreadPool(16));
        server.start();
    }

    public void stop() {
        if (server != null) server.stop(0);
    }

    // ---------------------------------------------------------------- plumbing

    private void handle(HttpExchange ex) throws IOException {
        int status;
        Object body;
        try {
            ex.getResponseHeaders().add("Access-Control-Allow-Origin", "*");
            if (ex.getRequestMethod().equals("GET") &&
                    (ex.getRequestURI().getPath().equals("/") ||
                     ex.getRequestURI().getPath().equals("/index.html"))) {
                try (var in = ApiServer.class.getResourceAsStream("/web/index.html")) {
                    if (in == null) {
                        byte[] missing = "Web page not found. Ensure src/web/index.html is included.".getBytes(StandardCharsets.UTF_8);
                        ex.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
                        ex.sendResponseHeaders(404, missing.length);
                        ex.getResponseBody().write(missing);
                    } else {
                        byte[] page = in.readAllBytes();
                        ex.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
                        ex.sendResponseHeaders(200, page.length);
                        ex.getResponseBody().write(page);
                    }
                    ex.close();
                    return;
                }
            }
            ex.getResponseHeaders().add("Access-Control-Allow-Headers", "Authorization, Content-Type");
            ex.getResponseHeaders().add("Access-Control-Allow-Methods", "GET, POST, PATCH, OPTIONS");
            if (ex.getRequestMethod().equals("OPTIONS")) {
                status = 204;
                body = null;
            } else {
                Response r = route(ex);
                status = r.status();
                body = r.body();
            }
        } catch (ApiException e) {
            status = e.status;
            body = Map.of("error", e.getMessage());
        } catch (IllegalArgumentException e) {
            status = 400;
            body = Map.of("error", e.getMessage());
        } catch (Exception e) {
            e.printStackTrace();
            status = 500;
            body = Map.of("error", "Internal server error");
        }
        System.out.println(ex.getRequestMethod() + " " + ex.getRequestURI().getPath() + " -> " + status);
        if (body == null) {
            ex.sendResponseHeaders(status, -1);
        } else {
            byte[] bytes = Json.stringify(body).getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
            ex.sendResponseHeaders(status, bytes.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(bytes);
            }
        }
        ex.close();
    }

    private static Response ok(Object body)      { return new Response(200, body); }
    private static Response created(Object body) { return new Response(201, body); }

    private User auth(HttpExchange ex) {
        String h = ex.getRequestHeaders().getFirst("Authorization");
        if (h == null || !h.startsWith("Bearer ")) throw ApiException.unauthorized("Missing 'Authorization: Bearer <token>' header");
        long id = Security.verifyToken(h.substring(7).trim());
        if (id < 0) throw ApiException.unauthorized("Invalid or expired token");
        return svc.getUser(id);
    }

    private static Map<String, Object> body(HttpExchange ex) throws IOException {
        String text = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        if (text.isBlank()) return new LinkedHashMap<>();
        return Json.parseObject(text);
    }

    private static Map<String, String> query(HttpExchange ex) {
        Map<String, String> q = new HashMap<>();
        String raw = ex.getRequestURI().getRawQuery();
        if (raw == null || raw.isBlank()) return q;
        for (String pair : raw.split("&")) {
            int i = pair.indexOf('=');
            String k = i < 0 ? pair : pair.substring(0, i);
            String v = i < 0 ? "" : pair.substring(i + 1);
            q.put(URLDecoder.decode(k, StandardCharsets.UTF_8), URLDecoder.decode(v, StandardCharsets.UTF_8));
        }
        return q;
    }

    private static String str(Map<String, Object> b, String k) {
        Object v = b.get(k);
        return v == null ? null : String.valueOf(v);
    }

    private static String req(Map<String, Object> b, String k) {
        String v = str(b, k);
        if (v == null || v.isBlank()) throw ApiException.bad(k + " is required");
        return v;
    }

    private static int intOf(Map<String, Object> b, String k, int def) {
        Object v = b.get(k);
        if (v == null) return def;
        if (v instanceof Number n) return n.intValue();
        try { return Integer.parseInt(String.valueOf(v).trim()); }
        catch (NumberFormatException e) { throw ApiException.bad(k + " must be a number"); }
    }

    private static Double dblOrNull(Map<String, Object> b, String k) {
        Object v = b.get(k);
        if (v == null) return null;
        if (v instanceof Number n) return n.doubleValue();
        try { return Double.parseDouble(String.valueOf(v).trim()); }
        catch (NumberFormatException e) { throw ApiException.bad(k + " must be a number"); }
    }

    private static List<String> strList(Map<String, Object> b, String k) {
        Object v = b.get(k);
        if (v == null) return new ArrayList<>();
        if (!(v instanceof List<?> l)) throw ApiException.bad(k + " must be a list like [\"A\",\"B\"]");
        List<String> out = new ArrayList<>();
        for (Object o : l) out.add(String.valueOf(o));
        return out;
    }

    private static long id(String s) {
        try { return Long.parseLong(s); }
        catch (NumberFormatException e) { throw ApiException.bad("'" + s + "' is not a valid id"); }
    }

    private static LocalDateTime dateTime(String s) {
        try { return LocalDateTime.parse(s); }
        catch (DateTimeParseException e) { throw ApiException.bad("departure_time must look like 2026-12-12T09:00"); }
    }

    private static LocalTime time(String s, String field) {
        try { return LocalTime.parse(s); }
        catch (DateTimeParseException e) { throw ApiException.bad(field + " must look like 09:00"); }
    }

    // ----------------------------------------------------------------- routing

    private Response route(HttpExchange ex) throws IOException {
        String m = ex.getRequestMethod();
        String path = ex.getRequestURI().getPath();
        if (path.length() > 1 && path.endsWith("/")) path = path.substring(0, path.length() - 1);
        String[] seg = path.equals("/") ? new String[0] : path.substring(1).split("/");
        int n = seg.length;

        if (n == 0) {
            Map<String, Object> info = new LinkedHashMap<>();
            info.put("service", "Commute & Carpool Slot Matcher API");
            info.put("status", "running");
            info.put("hint", "Register with POST /api/auth/register, then see README for all endpoints");
            return ok(info);
        }
        if (!seg[0].equals("api")) throw ApiException.notFound("Unknown path " + path);

        // ---- auth (no token needed for register/login)
        if (n == 3 && seg[1].equals("auth")) {
            if (m.equals("POST") && seg[2].equals("register")) {
                Map<String, Object> b = body(ex);
                User u = svc.register(req(b, "name"), str(b, "phone"), str(b, "email"), str(b, "password"),
                        str(b, "role"), str(b, "vehicle_info"));
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("user", u.toMap());
                out.put("token", Security.createToken(u.id, u.role, 7 * 24 * 3600));
                return created(out);
            }
            if (m.equals("POST") && seg[2].equals("login")) {
                Map<String, Object> b = body(ex);
                User u = svc.login(str(b, "email_or_phone"), str(b, "password"));
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("user", u.toMap());
                out.put("token", Security.createToken(u.id, u.role, 7 * 24 * 3600));
                return ok(out);
            }
            if (m.equals("POST") && seg[2].equals("verify")) {
                User u = auth(ex);
                svc.verifyPhone(u, str(body(ex), "otp"));
                return ok(Map.of("user", u.toMap()));
            }
        }

        // ---- everything below needs a logged-in user
        User me = auth(ex);

        if (n == 3 && seg[1].equals("users") && seg[2].equals("me") && m.equals("GET")) {
            return ok(Map.of("user", me.toMap()));
        }

        // ---- rides
        if (n == 2 && seg[1].equals("rides") && m.equals("POST")) {
            Map<String, Object> b = body(ex);
            Ride r = svc.publishRide(me, req(b, "origin"), req(b, "destination"), strList(b, "waypoints"),
                    dateTime(req(b, "departure_time")), intOf(b, "total_seats", 0),
                    Optional.ofNullable(dblOrNull(b, "price_per_seat")).orElse(0.0));
            return created(Map.of("ride", svc.rideView(r)));
        }
        if (n == 3 && seg[1].equals("rides") && m.equals("GET")) {
            if (seg[2].equals("search")) {
                Map<String, String> q = query(ex);
                LocalDate date;
                try { date = LocalDate.parse(q.getOrDefault("date", LocalDate.now().toString())); }
                catch (DateTimeParseException e) { throw ApiException.bad("date must look like 2026-12-12"); }
                LocalTime t = q.get("time") == null ? null : time(q.get("time"), "time");
                int window;
                try { window = Integer.parseInt(q.getOrDefault("time_window", "30")); }
                catch (NumberFormatException e) { throw ApiException.bad("time_window must be a number of minutes"); }
                List<Map<String, Object>> found = svc.search(q.get("origin"), q.get("destination"), date, t, window);
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("count", found.size());
                out.put("rides", found);
                return ok(out);
            }
            if (seg[2].equals("mine")) {
                return ok(Map.of("rides", svc.myRides(me)));
            }
            return ok(Map.of("ride", svc.rideView(svc.getRide(id(seg[2])))));
        }
        if (n == 4 && seg[1].equals("rides")) {
            long rideId = id(seg[2]);
            if (m.equals("POST") && seg[3].equals("book")) {
                Map<String, Object> b = body(ex);
                Booking bk = svc.book(me, rideId, str(b, "pickup_point"), intOf(b, "seats", 1));
                return created(Map.of("booking", svc.bookingView(bk)));
            }
            if (m.equals("PATCH") && seg[3].equals("complete")) {
                Ride r = svc.complete(me, rideId, dblOrNull(body(ex), "total_trip_cost"));
                return ok(Map.of("ride", svc.rideView(r)));
            }
            if (m.equals("GET") && seg[3].equals("bookings")) {
                return ok(Map.of("bookings", svc.rideBookings(me, rideId)));
            }
        }

        // ---- bookings
        if (n == 3 && seg[1].equals("bookings") && seg[2].equals("mine") && m.equals("GET")) {
            return ok(Map.of("bookings", svc.myBookings(me)));
        }
        if (n == 4 && seg[1].equals("bookings") && seg[3].equals("status") && m.equals("PATCH")) {
            Booking bk = svc.updateBookingStatus(me, id(seg[2]), str(body(ex), "status"));
            return ok(Map.of("booking", svc.bookingView(bk)));
        }

        // ---- recurring schedules
        if (n == 2 && seg[1].equals("recurring")) {
            if (m.equals("POST")) {
                Map<String, Object> b = body(ex);
                RecurringSchedule rs = svc.createRecurring(me, strList(b, "days_of_week"),
                        time(req(b, "departure_time"), "departure_time"), req(b, "origin"), req(b, "destination"),
                        strList(b, "waypoints"), intOf(b, "total_seats", 0),
                        Optional.ofNullable(dblOrNull(b, "price_per_seat")).orElse(0.0));
                return created(Map.of("schedule", rs.toMap()));
            }
            if (m.equals("GET")) return ok(Map.of("schedules", svc.mySchedules(me)));
        }

        // ---- admin / testing: run the nightly job on demand
        if (n == 3 && seg[1].equals("admin") && seg[2].equals("run-nightly-job") && m.equals("POST")) {
            return ok(svc.runNightlyJob());
        }

        throw ApiException.notFound("No route for " + m + " " + path);
    }
}
