package com.carpool;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** Run this class to start the API server (default port 8080). */
public class Main {
    public static void main(String[] args) throws Exception {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 8080;
        CarpoolService svc = new CarpoolService();
        new ApiServer(svc).start(port);
        scheduleNightlyJob(svc);
        System.out.println("==============================================");
        System.out.println(" Carpool Slot Matcher API running");
        System.out.println(" http://localhost:" + port + "/");
        System.out.println(" Stop it with the red square in Eclipse's Console");
        System.out.println("==============================================");
    }

    /** Runs the nightly job every day at 00:05: expires old rides and creates tomorrow's recurring rides. */
    private static void scheduleNightlyJob(CarpoolService svc) {
        ScheduledExecutorService ses = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "nightly-job");
            t.setDaemon(true);
            return t;
        });
        LocalDateTime next = LocalDate.now().plusDays(1).atTime(0, 5);
        long initialDelay = Duration.between(LocalDateTime.now(), next).getSeconds();
        ses.scheduleAtFixedRate(() -> {
            try {
                System.out.println("[nightly-job] " + svc.runNightlyJob());
            } catch (Exception e) {
                e.printStackTrace();
            }
        }, initialDelay, TimeUnit.DAYS.toSeconds(1), TimeUnit.SECONDS);
    }
}
