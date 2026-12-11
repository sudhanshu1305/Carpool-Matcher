# Commute & Carpool Slot Matcher API (Java 17+, no external libraries)

Run `com.carpool.Main` to start the server on http://localhost:8080
Then run `com.carpool.demo.ApiDemo` to watch the full flow, or `com.carpool.demo.ConcurrencyDemo` (no server needed) to prove double-booking is impossible.

Data is kept in memory, so it resets when you stop the server.

## Endpoints (send `Authorization: Bearer <token>` on everything except register/login)
POST  /api/auth/register          {name,email|phone,password,role(DRIVER|PASSENGER),vehicle_info}
POST  /api/auth/login             {email_or_phone,password}
POST  /api/auth/verify            {otp:"123456"}   (only for phone-only accounts; demo OTP)
GET   /api/users/me
POST  /api/rides                  {origin,destination,waypoints[],departure_time:"2026-12-12T09:00",total_seats,price_per_seat}
GET   /api/rides/search?origin=&destination=&date=2026-12-12&time=09:00&time_window=30
GET   /api/rides/mine
GET   /api/rides/{id}
POST  /api/rides/{id}/book        {pickup_point,seats}
GET   /api/rides/{id}/bookings    (driver)
PATCH /api/bookings/{id}/status   {status: APPROVED|REJECTED|CANCELLED}
GET   /api/bookings/mine
PATCH /api/rides/{id}/complete    {total_trip_cost?}  -> settlement
POST  /api/recurring              {days_of_week:["MON","TUE"],departure_time:"08:30",origin,destination,waypoints[],total_seats,price_per_seat}
GET   /api/recurring
POST  /api/admin/run-nightly-job  (also runs automatically daily at 00:05)

Optional env vars: CARPOOL_SECRET (JWT key), CARPOOL_ORG_DOMAINS=campus.edu,techpark.com (only these email domains are verified).


## Web interface
After importing the project into Eclipse and running `com.carpool.Main`, open
http://localhost:8080/ in your browser. The web dashboard supports registration/login,
ride search, publishing rides, booking requests, driver approval/rejection, cancellation,
ride completion/settlement, and recurring schedules. Keep the Java server running while
using the webpage. Demo data is held in memory and resets when the server stops.
