package travel.tripforge.search.clients;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.retry.annotation.Backoff;
import org.springframework.retry.annotation.Retryable;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** {@code POST /quotes} on pricing: one quote for many items. */
@Component
public class PricingClient {

    private final RestClient http;

    public PricingClient(RestClient.Builder builder, @Value("${clients.pricing-url}") String baseUrl) {
        this.http = builder.baseUrl(baseUrl).build();
    }

    /** @param units seats, room-nights or car-days */
    public record Item(String type, String itemId, BigDecimal fare, String currency, int units) {
    }

    record QuoteRequest(String customerId, List<Item> items) {
    }

    /** The parts of a pricing quote search uses; lines are in the order of the request's items. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Quote(UUID id, String currency, List<Line> lines) {
        @JsonIgnoreProperties(ignoreUnknown = true)
        public record Line(String itemId, BigDecimal total) {
        }
    }

    /** A failed quote is asked for again (up to 3 attempts) before the kind is given up. */
    @Retryable(retryFor = RestClientException.class, maxAttempts = 3, backoff = @Backoff(delay = 100, multiplier = 2))
    public Quote quote(String customerId, List<Item> items) {
        return http.post().uri("/quotes").body(new QuoteRequest(customerId, items)).retrieve().body(Quote.class);
    }
}
