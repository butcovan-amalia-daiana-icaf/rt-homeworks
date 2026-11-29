package ssatr.tracker;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.ConnectionFactory;

/**
 * Consumă pozițiile vehiculelor din RabbitMQ (exchange-ul fanout cluj.vehicles)
 * printr-o coadă proprie, temporară, și păstrează ultima poziție a fiecărui
 * vehicul de pe linia aleasă.
 */
public class VehicleFeed implements AutoCloseable {

    private final int routeId;
    private final ObjectMapper mapper = new ObjectMapper();
    private final Map<Integer, Vehicle> latest = new ConcurrentHashMap<>();
    private final AtomicLong received = new AtomicLong();

    private Connection connection;
    private Channel channel;

    public VehicleFeed(int routeId) {
        this.routeId = routeId;
    }

    public void start() throws Exception {
        ConnectionFactory factory = new ConnectionFactory();
        factory.setHost(Config.rabbitHost());
        factory.setPort(Config.rabbitPort());
        factory.setUsername(Config.rabbitUser());
        factory.setPassword(Config.rabbitPass());
        factory.setAutomaticRecoveryEnabled(true);

        connection = factory.newConnection("tracker-" + Config.STUDENT);
        channel = connection.createChannel();

        // parametrii trebuie să se potrivească cu ai serverului: fanout, nedurabil
        channel.exchangeDeclare(Config.VEHICLES_EXCHANGE, "fanout");
        // coadă temporară, exclusivă: doar a noastră, se șterge la închiderea conexiunii
        String queue = channel.queueDeclare().getQueue();
        channel.queueBind(queue, Config.VEHICLES_EXCHANGE, "");

        channel.basicConsume(queue, true,
                (tag, message) -> onMessage(new String(message.getBody(), StandardCharsets.UTF_8)),
                tag -> { });
        System.out.println("RabbitMQ: conectat, ascult " + Config.VEHICLES_EXCHANGE);
    }

    private void onMessage(String json) {
        received.incrementAndGet();
        try {
            JsonNode n = mapper.readTree(json);
            if (n.path("route_id").asInt(-1) != routeId) return;       // altă linie
            if (!n.hasNonNull("lat") || !n.hasNonNull("lon") || !n.hasNonNull("timestamp")) return; // câmpuri lipsă
            Vehicle v = new Vehicle(
                    n.path("id").asInt(),
                    n.path("label").asText(""),
                    n.hasNonNull("trip_id") ? n.get("trip_id").asText() : null,
                    n.get("lat").asDouble(),
                    n.get("lon").asDouble(),
                    n.path("speed").asDouble(0),
                    OffsetDateTime.parse(n.get("timestamp").asText()).toInstant());
            // păstrăm doar poziția cea mai nouă a fiecărui vehicul
            latest.merge(v.id(), v, (old, nw) -> nw.timestamp().isBefore(old.timestamp()) ? old : nw);
        } catch (Exception e) {
            // mesaj stricat: îl ignorăm, datele reale au imperfecțiuni
        }
    }

    /** Ultimele poziții ale vehiculelor liniei alese. */
    public Collection<Vehicle> vehicles() {
        return latest.values();
    }

    /** Numărul total de mesaje primite (toate liniile), pentru diagnostic. */
    public long received() {
        return received.get();
    }

    @Override
    public void close() {
        try {
            if (channel != null && channel.isOpen()) channel.close();
            if (connection != null && connection.isOpen()) connection.close();
        } catch (Exception e) {
            // la oprire nu mai contează
        }
    }
}