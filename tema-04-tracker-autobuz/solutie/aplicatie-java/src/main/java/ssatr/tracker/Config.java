package ssatr.tracker;

import java.util.ArrayList;
import java.util.List;

/**
 * Setările aplicației. Secretele (cheia API, contul RabbitMQ) se citesc din
 * variabile de mediu: NU se scriu în cod și NU se urcă pe GitHub.
 */
public final class Config {

    private Config() {}

    /** numele vostru, identic cu STUDENT din config.h al plăcii */
    public static final String STUDENT = "butcovan-amalia";

    public static final String MQTT_BROKER = "tcp://control.aut.utcluj.ro:11188";

    /** ID-ul plăcii (se afișează pe Serial la pornire); se poate schimba la rulare */
    public static final String DEFAULT_DEVICE_ID = "esp32-c18c48";

    public static final String VEHICLES_EXCHANGE = "cluj.vehicles";

    // ---- parametrii estimării (explicați în README) ----
    /** la câte secunde se recalculează și se trimite starea către placă */
    public static final int UPDATE_PERIOD_S = 5;
    /** o poziție mai veche de atât este ignorată */
    public static final long VEHICLE_MAX_AGE_S = 120;
    /** un vehicul mai departe de atât de traseu este ignorat (poziție greșită / abatere) */
    public static final double MAX_OFF_ROUTE_M = 150;
    /** un vehicul care a depășit stația cu mai puțin de atât se consideră încă „la stație” */
    public static final double PASSED_M = 30;
    /** sub această distanță sau sub acest timp, autobuzul este „la stație” */
    public static final double AT_STOP_M = 100;
    public static final double AT_STOP_ETA_S = 30;
    /** viteza folosită pentru ETA când vehiculul stă sau nu raportează viteza */
    public static final double DEFAULT_SPEED_KMH = 15;
    public static final double MIN_SPEED_KMH = 8;
    public static final double MAX_SPEED_KMH = 40;
    /** LEAVE = sosește în cel mult (timp de mers + 60 s); SOON = (timp de mers + 300 s) */
    public static final int LEAVE_MARGIN_S = 60;
    public static final int SOON_MARGIN_S = 300;

    // ---- topic-uri MQTT ----
    /** kind: "commands" (Java → placă), "button" și "status" (placă → Java) */
    public static String topic(String deviceId, String kind) {
        return "ssatr/" + STUDENT + "/devices/" + deviceId + "/" + kind;
    }

    // ---- secrete din variabile de mediu ----
    public static String apiUrl() {
        String u = env("URL_APLICATIE", "https://control.aut.utcluj.ro/publictransport");
        return u.endsWith("/") ? u.substring(0, u.length() - 1) : u;
    }

    public static String apiKey() { return need("CHEIE_API"); }
    public static String rabbitHost() { return env("RABBIT_HOST", "control.aut.utcluj.ro"); }
    public static int rabbitPort() { return Integer.parseInt(env("RABBIT_PORT", "11156")); }
    public static String rabbitUser() { return need("RABBIT_USER"); }
    public static String rabbitPass() { return need("RABBIT_PASS"); }

    /** Oprește programul cu un mesaj clar dacă lipsesc variabilele obligatorii. */
    public static void checkEnvironment() {
        List<String> missing = new ArrayList<>();
        for (String name : new String[] {"CHEIE_API", "RABBIT_USER", "RABBIT_PASS"}) {
            String v = System.getenv(name);
            if (v == null || v.isBlank()) missing.add(name);
        }
        if (!missing.isEmpty()) {
            System.err.println("Lipsesc variabilele de mediu: " + String.join(", ", missing));
            System.err.println("In PowerShell:  $env:CHEIE_API=\"...\"; $env:RABBIT_USER=\"...\"; $env:RABBIT_PASS=\"...\"");
            System.exit(1);
        }
    }

    private static String env(String name, String fallback) {
        String v = System.getenv(name);
        return (v == null || v.isBlank()) ? fallback : v.trim();
    }

    private static String need(String name) {
        String v = System.getenv(name);
        if (v == null || v.isBlank()) throw new IllegalStateException("Lipseste variabila de mediu " + name);
        return v.trim();
    }
}