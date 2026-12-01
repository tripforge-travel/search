package travel.tripforge.search.search;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * @param resultsPerKind  results returned per kind (flights, return flights, hotels, cars)
 * @param inventoryLimit  items asked from each inventory service (cheapest first) before pricing and sorting
 * @param recentTtl       how long a search is answered from the recent-search store
 */
@ConfigurationProperties("search")
public record SearchProperties(
        @DefaultValue("20") int resultsPerKind,
        @DefaultValue("50") int inventoryLimit,
        @DefaultValue("5m") Duration recentTtl) {
}
