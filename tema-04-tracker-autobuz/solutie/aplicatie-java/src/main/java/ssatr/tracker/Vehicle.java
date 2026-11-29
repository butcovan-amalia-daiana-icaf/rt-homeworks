package ssatr.tracker;

import java.time.Instant;

/** Ultima poziție cunoscută a unui vehicul (dintr-un mesaj RabbitMQ). */
public record Vehicle(int id, String label, String tripId, double lat, double lon,
                      double speedKmh, Instant timestamp) {
}