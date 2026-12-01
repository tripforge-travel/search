package travel.tripforge.search.clients;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Map;

/**
 * {@code GET /items} on one inventory service (flights, hotels or cars). Items are passed through as JSON;
 * search relies on each item's {@code id}, {@code fare} (per unit) and {@code currency}.
 */
public class InventoryClient {

    private static final ParameterizedTypeReference<List<JsonNode>> ITEMS = new ParameterizedTypeReference<>() {
    };

    private final String name;
    private final RestClient http;

    public InventoryClient(String name, RestClient http) {
        this.name = name;
        this.http = http;
    }

    public String name() {
        return name;
    }

    public List<JsonNode> find(Map<String, Object> query) {
        List<JsonNode> items = http.get()
                .uri(b -> {
                    b.path("/items");
                    query.forEach(b::queryParam);
                    return b.build();
                })
                .retrieve()
                .body(ITEMS);
        return items == null ? List.of() : items;
    }
}
