package travel.tripforge.search.search;

import com.fasterxml.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Results per kind, cheapest first, priced for the customer in {@code currency}.
 *
 * @param warnings kinds that could not be searched or priced (their list is empty)
 * @param cached   true when answered from the recent-search store
 */
public record SearchResponse(
        UUID searchId,
        String currency,
        List<Result> flights,
        List<Result> returnFlights,
        List<Result> hotels,
        List<Result> cars,
        List<String> warnings,
        boolean cached,
        Instant searchedAt) {

    /**
     * @param item    the item as its inventory service returned it
     * @param price   the customer's total price for this item (all units) in the search currency
     * @param quoteId the pricing quote the price comes from
     */
    public record Result(String id, JsonNode item, Price price, UUID quoteId) {
    }

    public record Price(BigDecimal amount, String currency) {
    }

    public SearchResponse fromCache() {
        return new SearchResponse(searchId, currency, flights, returnFlights, hotels, cars, warnings, true, searchedAt);
    }
}
