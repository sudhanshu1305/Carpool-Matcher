# 🚗 Carpool & Commute Slot Matcher

A Java-based Carpool Matching API that helps drivers and passengers connect, publish rides, find available seats, manage bookings, and coordinate shared journeys.

The project includes a web dashboard and REST API, with support for recurring rides, booking management, driver approvals, and trip settlement.

## ✨ Features

- **User Registration & Login** – Register as a Driver or Passenger.
- **Authentication** – Token-based authentication for protected API endpoints.
- **Ride Publishing** – Drivers can publish rides with origin, destination, departure time, available seats, and price.
- **Ride Search** – Find matching rides based on location, date, and time.
- **Booking Management** – Passengers can request seats in available rides.
- **Driver Controls** – Drivers can approve or reject booking requests.
- **Ride Cancellation** – Manage booking cancellations.
- **Trip Completion** – Complete rides and manage trip settlements.
- **Recurring Rides** – Create schedules for rides on selected days.
- **Concurrency Protection** – Prevent double-booking of available seats.
- **Nightly Job** – Supports an automatic daily recurring-ride job.

## 🛠️ Technologies Used

- Java 17+
- REST API
- HTTP Server
- JSON-based API communication
- HTML, CSS and JavaScript
- Eclipse IDE
- No external Java libraries required

## 📸 Web Interface

The project includes a browser-based dashboard for managing carpool activities.

Available dashboard operations:

- User registration and login
- Search for matching rides
- Publish a ride
- Send booking requests
- Approve or reject booking requests
- Cancel bookings
- Complete rides and manage settlements
- Create recurring ride schedules

## 🚀 Getting Started

### Prerequisites

- Java JDK 17 or later
- Eclipse IDE (recommended)
- A web browser

### 1. Clone the Repository

```bash
git clone https://github.com/sudhanshu1305/Carpool-Matcher.git
```

### 2. Import into Eclipse

1. Open Eclipse IDE.
2. Select **File → Import**.
3. Choose **Existing Projects into Workspace**.
4. Browse to the cloned project folder.
5. Finish the import.

### 3. Run the Application

Locate:

`src/com/carpool/Main.java`

Right-click the file and select:

**Run As → Java Application**

### 4. Open the Web Dashboard

Open your browser and visit:

http://localhost:8080/

Keep the Java server running while using the dashboard.

## 🔌 API Endpoints

All endpoints require:

`Authorization: Bearer <token>`

Except registration and login.

| Method | Endpoint | Description |
|---|---|---|
| POST | `/api/auth/register` | Register a user |
| POST | `/api/auth/login` | Login |
| POST | `/api/auth/verify` | Verify demo OTP |
| GET | `/api/users/me` | Get current user |
| POST | `/api/rides` | Publish a ride |
| GET | `/api/rides/search` | Search matching rides |
| GET | `/api/rides/mine` | Get your rides |
| GET | `/api/rides/{id}` | Get ride details |
| POST | `/api/rides/{id}/book` | Request a booking |
| GET | `/api/rides/{id}/bookings` | View ride bookings (driver) |
| PATCH | `/api/bookings/{id}/status` | Update booking status |
| GET | `/api/bookings/mine` | View your bookings |
| PATCH | `/api/rides/{id}/complete` | Complete a ride |
| POST | `/api/recurring` | Create recurring ride |
| GET | `/api/recurring` | View recurring rides |
| POST | `/api/admin/run-nightly-job` | Run nightly job |

## 🧪 Demo & Testing

The project includes two demo classes:

**ApiDemo.java**

Runs the API demonstration flow.

**ConcurrencyDemo.java**

Demonstrates concurrency handling and protection against double-booking. This demo does not require the server.

Both classes are located in:

`com.carpool.demo`

## ⚙️ Configuration

Optional environment variables:

| Variable | Purpose |
|---|---|
| `CARPOOL_SECRET` | JWT signing key |
| `CARPOOL_ORG_DOMAINS` | Allowed email domains for verification |

Example:

```text
CARPOOL_ORG_DOMAINS=campus.edu,techpark.com
```

Only the configured email domains are treated as verified.

## ⚠️ Important Note

This project currently stores data **in memory**.

- Data resets when the server stops.
- No permanent database storage is configured.
- Keep the server running while accessing the web application.

## 🎯 Project Objective

The main objective of this project is to provide a simple platform for connecting drivers and passengers travelling along similar routes.

It demonstrates Java application development, REST API design, authentication, ride matching, booking workflows, recurring scheduling, and concurrency handling.

---

## 👨‍💻 Developer

**Sudhanshu**

GitHub: [@sudhanshu1305](https://github.com/sudhanshu1305)

**Project:** [Carpool & Commute Slot Matcher](https://github.com/sudhanshu1305/Carpool-Matcher)

⭐ If you find this project interesting, consider giving the repository a star!
