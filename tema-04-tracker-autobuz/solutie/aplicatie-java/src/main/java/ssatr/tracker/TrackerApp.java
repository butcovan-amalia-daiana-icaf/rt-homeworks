package ssatr.tracker;

import java.time.Instant;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Scanner;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import com.fasterxml.jackson.databind.JsonNode;

import ssatr.tracker.Estimator.Estimate;

/**
 * Aplicația Java a tracker-ului de autobuz.
 *
 * Rulare (din folderul aplicatie-java):   mvn -q compile exec:java
 *
 * Pași:
 *  1. utilizatorul alege linia, sensul și stația (date reale, API REST);
 *  2. aplicația ascultă pozițiile vehiculelor din RabbitMQ (cluj.vehicles);
 *  3. la fiecare UPDATE_PERIOD_S secunde calculează cât de aproape este cel mai apropiat
 *     autobuz și trimite plăcii, prin MQTT, mesajul  TRACK;<NIVEL>;<metri>;<secunde>;
 *  4. când placa trimite BOARDED (buton BOOT), aplicația oprește urmărirea.
 *
 * Comenzi în consolă după pornire:  r = reia urmărirea (trimite RESET plăcii),  q = ieșire.
 */
public class TrackerApp {

    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss");

    public static void main(String[] args) throws Exception {
        Config.checkEnvironment();
        Scanner in = new Scanner(System.in);
        CtpApi api = new CtpApi();

        // ---- 1. alegerea liniei, sensului și stației ----
        System.out.println("Descarc lista de linii...");
        JsonNode line = chooseLine(in, api.lines());
        int routeId = line.path("route_id").asInt();
        String lineName = line.path("line").asText();

        JsonNode direction = chooseDirection(in, api.line(routeId).path("directions"));
        String tripId = direction.path("trip_id").asText();
        JsonNode stop = chooseStop(in, direction.path("stops"));
        String stopName = stop.path("name").asText();

        List<double[]> points = new ArrayList<>();
        for (JsonNode p : direction.path("shape")) {
            points.add(new double[] {p.get(0).asDouble(), p.get(1).asDouble()});
        }
        Route route = new Route(points);
        double stopAlong = route.project(stop.path("lat").asDouble(), stop.path("lon").asDouble())[0];

        int walkMin = askInt(in, "Cate minute dureaza pana ajungi la statie? [5]: ", 5);
        System.out.print("ID-ul placii [" + Config.DEFAULT_DEVICE_ID + "]: ");
        String deviceId = in.nextLine().trim();
        if (deviceId.isEmpty()) deviceId = Config.DEFAULT_DEVICE_ID;

        // ---- 2. RabbitMQ (poziții) și MQTT (placa) ----
        VehicleFeed feed = new VehicleFeed(routeId);
        feed.start();

        MqttConnection mqtt = new MqttConnection();
        mqtt.connect();

        final String commandTopic = Config.topic(deviceId, "commands");
        AtomicBoolean boarded = new AtomicBoolean(false);
        AtomicLong lastStatusMs = new AtomicLong(0);

        mqtt.subscribe(Config.topic(deviceId, "button"), (topic, text) -> {
            // "deviceId;timestamp;BOARDED"
            if (text.endsWith("BOARDED")) {
                boarded.set(true);
                System.out.println(">>> Buton BOOT apasat pe placa: ai urcat in autobuz. Urmarirea s-a oprit. ('r' = reia)");
            }
        });
        mqtt.subscribe(Config.topic(deviceId, "status"), (topic, text) -> lastStatusMs.set(System.currentTimeMillis()));

        // ---- 3. bucla periodică de estimare ----
        final int walkS = walkMin * 60;
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        scheduler.scheduleAtFixedRate(() -> {
            try {
                if (boarded.get()) return;
                Estimate e = Estimator.estimate(feed.vehicles(), route, tripId, stopAlong, walkS, Instant.now());
                mqtt.publish(commandTopic, "TRACK;" + e.level() + ";" + e.distM() + ";" + e.etaS());

                boolean boardAlive = System.currentTimeMillis() - lastStatusMs.get() < 15_000;
                System.out.printf("[%s] linia %s -> %s | %s | placa: %s | RabbitMQ: %d mesaje%n",
                        LocalTime.now().format(CLOCK), lineName, stopName,
                        describe(e), boardAlive ? "activa" : "NU raspunde", feed.received());
            } catch (Exception ex) {
                System.out.println("Eroare in ciclul de estimare: " + ex);
            }
        }, 0, Config.UPDATE_PERIOD_S, TimeUnit.SECONDS);

        System.out.println("Urmarire pornita. Comenzi: r = reia dupa urcare, q = iesire.");

        // ---- 4. comenzi de la tastatură ----
        while (in.hasNextLine()) {
            String cmd = in.nextLine().trim();
            if (cmd.equalsIgnoreCase("q")) break;
            if (cmd.equalsIgnoreCase("r")) {
                boarded.set(false);
                mqtt.publish(commandTopic, "RESET");
                System.out.println("Urmarire reluata.");
            }
        }

        scheduler.shutdownNow();
        feed.close();
        mqtt.close();
        System.out.println("La revedere!");
    }

    private static String describe(Estimate e) {
        if (e.level() == Level.NONE) return "niciun autobuz pe sensul ales (NONE)";
        return String.format("autobuz %s la %d m, ~%d min %02d s -> %s",
                e.vehicleLabel(), e.distM(), e.etaS() / 60, e.etaS() % 60, e.level());
    }

    // ---------------------------------------------------------------- alegeri din consolă

    private static JsonNode chooseLine(Scanner in, JsonNode lines) {
        while (true) {
            System.out.print("Linia (ex. 24B, 25, M26): ");
            String name = in.nextLine().trim();
            List<JsonNode> matches = new ArrayList<>();
            for (JsonNode l : lines) {
                if (l.path("line").asText().equalsIgnoreCase(name)) matches.add(l);
            }
            if (matches.isEmpty()) {
                System.out.println("Nu exista linia \"" + name + "\". Linii disponibile:");
                StringBuilder sb = new StringBuilder();
                for (JsonNode l : lines) sb.append(l.path("line").asText()).append("  ");
                System.out.println(sb);
                continue;
            }
            if (matches.size() == 1) return matches.get(0);
            // linia nu este unică (ex. două linii „12”): alegem după nume
            System.out.println("Mai multe linii cu acest numar:");
            for (int i = 0; i < matches.size(); i++) {
                System.out.printf("  [%d] %s (%s)%n", i, matches.get(i).path("name").asText(),
                        matches.get(i).path("type").asText());
            }
            return matches.get(askIndex(in, "Alege: ", matches.size()));
        }
    }

    private static JsonNode chooseDirection(Scanner in, JsonNode directions) {
        List<JsonNode> list = new ArrayList<>();
        directions.forEach(list::add);
        System.out.println("Sensuri:");
        for (int i = 0; i < list.size(); i++) {
            System.out.printf("  [%d] spre %s%n", i, list.get(i).path("headsign").asText());
        }
        return list.get(askIndex(in, "Alege sensul: ", list.size()));
    }

    private static JsonNode chooseStop(Scanner in, JsonNode stops) {
        List<JsonNode> list = new ArrayList<>();
        stops.forEach(list::add);
        System.out.println("Statii (in ordinea parcurgerii):");
        for (int i = 0; i < list.size(); i++) {
            System.out.printf("  [%d] %s%n", i, list.get(i).path("name").asText());
        }
        return list.get(askIndex(in, "Alege statia: ", list.size()));
    }

    private static int askIndex(Scanner in, String prompt, int size) {
        while (true) {
            System.out.print(prompt);
            try {
                int i = Integer.parseInt(in.nextLine().trim());
                if (i >= 0 && i < size) return i;
            } catch (NumberFormatException ignored) {
                // reîntrebăm
            }
            System.out.println("Introdu un numar intre 0 si " + (size - 1) + ".");
        }
    }

    private static int askInt(Scanner in, String prompt, int fallback) {
        System.out.print(prompt);
        try {
            return Integer.parseInt(in.nextLine().trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}