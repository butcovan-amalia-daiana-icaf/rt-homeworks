package ssatr.tracker;

import java.nio.charset.StandardCharsets;
import java.util.function.BiConsumer;

import org.eclipse.paho.client.mqttv3.MqttClient;
import org.eclipse.paho.client.mqttv3.MqttConnectOptions;
import org.eclipse.paho.client.mqttv3.MqttException;
import org.eclipse.paho.client.mqttv3.MqttMessage;
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;

/** Conexiunea la brokerul MQTT al cursului (ca în temele anterioare). */
public class MqttConnection implements AutoCloseable {

    private final MqttClient client;

    public MqttConnection() throws MqttException {
        // ID unic pe broker: doi clienți cu același ID se deconectează unul pe altul
        String clientId = Config.STUDENT + "-tracker-java-" + System.currentTimeMillis();
        client = new MqttClient(Config.MQTT_BROKER, clientId, new MemoryPersistence());
    }

    public void connect() throws MqttException {
        MqttConnectOptions options = new MqttConnectOptions();
        options.setCleanSession(true);
        options.setAutomaticReconnect(true);
        client.connect(options);
        System.out.println("MQTT: conectat la " + Config.MQTT_BROKER);
    }

    /** Publică text (QoS 1). */
    public void publish(String topic, String text) {
        try {
            MqttMessage message = new MqttMessage(text.getBytes(StandardCharsets.UTF_8));
            message.setQos(1);
            client.publish(topic, message);
        } catch (MqttException e) {
            System.out.println("Eroare la publicare pe " + topic + ": " + e.getMessage());
        }
    }

    /** Abonare; handler primește (topic, text). Rulează pe thread-ul bibliotecii Paho: să fie scurt. */
    public void subscribe(String topicFilter, BiConsumer<String, String> handler) throws MqttException {
        client.subscribe(topicFilter, 1,
                (topic, message) -> handler.accept(topic, new String(message.getPayload(), StandardCharsets.UTF_8)));
        System.out.println("MQTT: abonat la " + topicFilter);
    }

    @Override
    public void close() {
        try {
            client.disconnect();
            client.close();
        } catch (MqttException e) {
            // la oprire nu mai contează
        }
    }
}