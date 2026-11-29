package ssatr.tracker;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** Clientul API-ului REST „CTP Cluj live” (liniile, traseul și stațiile). */
public class CtpApi {

    private final HttpClient http = HttpClient.newHttpClient();
    private final ObjectMapper mapper = new ObjectMapper();

    private JsonNode get(String path) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(Config.apiUrl() + path))
                .header("X-API-Key", Config.apiKey())
                .GET()
                .build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new IOException("HTTP " + response.statusCode() + " la " + path + ": " + response.body());
        }
        return mapper.readTree(response.body());
    }

    /** Toate liniile: [{route_id, line, name, type, directions:[...]}, ...] */
    public JsonNode lines() throws IOException, InterruptedException {
        return get("/api/lines").path("lines");
    }

    /** Traseul și stațiile unei linii: {directions:[{trip_id, headsign, shape, stops}, ...]} */
    public JsonNode line(int routeId) throws IOException, InterruptedException {
        return get("/api/line?route_id=" + routeId);
    }
}