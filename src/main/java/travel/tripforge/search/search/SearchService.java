package travel.tripforge.search.search;

import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import travel.tripforge.search.clients.CurrencyClient;
import travel.tripforge.search.clients.InventoryClient;
import travel.tripforge.search.clients.PricingClient;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.ToIntFunction;

/**
 * One search across flights, hotels and cars:
 * <ol>
 *   <li>answer from the recent-search store if the same search ran in the last 5 minutes;</li>
 *   <li>ask flights (outbound and return), hotels and cars for matching items, in parallel;</li>
 *   <li>price each kind's items for the customer with one pricing quote;</li>
 *   <li>convert every price into the customer's currency with one currency call;</li>
 *   <li>sort each kind by price and keep the first {@code search.results-per-kind}.</li>
 * </ol>
 * A kind whose inventory or pricing call fails comes back empty with a warning; such a partial answer is
 * not stored as a recent search.
 */
@Service
public class SearchService {

    private static final Logger log = LoggerFactory.getLogger(SearchService.class);

    private final Inventories inventories;
    private final PricingClient pricing;
    private final CurrencyClient currency;
    private final RecentSearchStore recent;
    private final SearchProperties properties;
    private final Executor executor;
    private final Clock clock;

    public SearchService(Inventories inventories, PricingClient pricing, CurrencyClient currency,
                         RecentSearchStore recent, SearchProperties properties,
                         @Qualifier("applicationTaskExecutor") Executor executor, Clock clock) {
        this.inventories = inventories;
        this.pricing = pricing;
        this.currency = currency;
        this.recent = recent;
        this.properties = properties;
        this.executor = executor;
        this.clock = clock;
    }

    /** Every requested kind failed. */
    public static class SearchUnavailable extends RuntimeException {
        public SearchUnavailable(String message) {
            super(message);
        }
    }

    private record Priced(String id, JsonNode item, BigDecimal amount, String currency, UUID quoteId) {
    }

    private record KindResult(String kind, List<Priced> items, String warning) {
        static KindResult notRequested(String kind) {
            return new KindResult(kind, List.of(), null);
        }
    }

    public SearchResponse search(SearchRequest request) {
        SearchRequest q = request.normalised();
        if (!q.flights() && q.rooms() == 0 && !q.car()) {
            throw new IllegalArgumentException("Nothing to search: set flights, rooms or car");
        }
        Optional<SearchResponse> hit = recent.find(q);
        if (hit.isPresent()) {
            return hit.get().fromCache();
        }

        int limit = properties.inventoryLimit();
        CompletableFuture<KindResult> outbound = !q.flights()
                ? CompletableFuture.completedFuture(KindResult.notRequested("flights"))
                : fetchAndPrice("flights", inventories.flights(), "FLIGHT", item -> q.travellers(), q.customerId(),
                        query("origin", q.origin(), "destination", q.destination(), "date", q.departDate(),
                                "passengers", q.travellers(), "limit", limit));
        CompletableFuture<KindResult> inbound = !q.flights() || q.returnDate() == null
                ? CompletableFuture.completedFuture(KindResult.notRequested("returnFlights"))
                : fetchAndPrice("returnFlights", inventories.flights(), "FLIGHT", item -> q.travellers(), q.customerId(),
                        query("origin", q.destination(), "destination", q.origin(), "date", q.returnDate(),
                                "passengers", q.travellers(), "limit", limit));
        CompletableFuture<KindResult> hotels = q.rooms() == 0
                ? CompletableFuture.completedFuture(KindResult.notRequested("hotels"))
                : fetchAndPrice("hotels", inventories.hotels(), "HOTEL", item -> q.rooms() * q.stayDays(), q.customerId(),
                        query("city", q.destination(), "checkIn", q.departDate(), "checkOut", q.stayEnd(),
                                "rooms", q.rooms(), "limit", limit));
        CompletableFuture<KindResult> cars = !q.car()
                ? CompletableFuture.completedFuture(KindResult.notRequested("cars"))
                : fetchAndPrice("cars", inventories.cars(), "CAR", item -> q.stayDays(), q.customerId(),
                        query("city", q.destination(), "pickupDate", q.departDate(), "dropoffDate", q.stayEnd(),
                                "limit", limit));

        CompletableFuture.allOf(outbound, inbound, hotels, cars).join();
        List<KindResult> kinds = List.of(outbound.join(), inbound.join(), hotels.join(), cars.join());

        List<String> warnings = kinds.stream().map(KindResult::warning).filter(w -> w != null).toList();
        long requested = (q.flights() ? 1 : 0) + (q.flights() && q.returnDate() != null ? 1 : 0)
                + (q.rooms() > 0 ? 1 : 0) + (q.car() ? 1 : 0);
        if (warnings.size() == requested) {
            throw new SearchUnavailable(String.join("; ", warnings));
        }

        Map<String, List<SearchResponse.Result>> results = convertAndRank(kinds, q.currency());
        SearchResponse response = new SearchResponse(UUID.randomUUID(), q.currency(),
                results.get("flights"), results.get("returnFlights"), results.get("hotels"), results.get("cars"),
                warnings, false, clock.instant());
        if (warnings.isEmpty()) {
            recent.save(q, response, properties.recentTtl());
        }
        return response;
    }

    private CompletableFuture<KindResult> fetchAndPrice(String kind, InventoryClient inventory, String type,
                                                        ToIntFunction<JsonNode> units, String customerId,
                                                        Map<String, Object> query) {
        return CompletableFuture.supplyAsync(() -> {
            List<JsonNode> items = inventory.find(query);
            if (items.isEmpty()) {
                return new KindResult(kind, List.of(), null);
            }
            List<PricingClient.Item> toPrice = items.stream()
                    .map(i -> new PricingClient.Item(type, i.path("id").asText(), i.path("fare").decimalValue(),
                            i.path("currency").asText(), units.applyAsInt(i)))
                    .toList();
            PricingClient.Quote quote = pricing.quote(customerId, toPrice);
            if (quote == null || quote.lines() == null || quote.lines().size() != items.size()) {
                throw new IllegalStateException("pricing returned an incomplete quote");
            }
            List<Priced> priced = new ArrayList<>(items.size());
            for (int i = 0; i < items.size(); i++) {
                JsonNode item = items.get(i);
                priced.add(new Priced(item.path("id").asText(), item, quote.lines().get(i).total(),
                        quote.currency(), quote.id()));
            }
            return new KindResult(kind, priced, null);
        }, executor).exceptionally(e -> {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            log.warn("Search of {} failed: {}", kind, cause.toString());
            return new KindResult(kind, List.of(), kind + " unavailable");
        });
    }

    /** Converts all prices with one currency call, then sorts each kind and keeps the first N. */
    private Map<String, List<SearchResponse.Result>> convertAndRank(List<KindResult> kinds, String target) {
        List<Priced> all = kinds.stream().flatMap(k -> k.items().stream()).toList();
        List<Priced> foreign = all.stream().filter(p -> !p.currency().equals(target)).toList();
        Map<Priced, BigDecimal> converted = new IdentityHashMap<>();
        if (!foreign.isEmpty()) {
            List<BigDecimal> amounts = currency.convert(target,
                    foreign.stream().map(p -> new CurrencyClient.Amount(p.currency(), p.amount())).toList());
            for (int i = 0; i < foreign.size(); i++) {
                converted.put(foreign.get(i), amounts.get(i));
            }
        }
        Map<String, List<SearchResponse.Result>> byKind = new LinkedHashMap<>();
        for (KindResult kind : kinds) {
            byKind.put(kind.kind(), kind.items().stream()
                    .map(p -> new SearchResponse.Result(p.id(), p.item(),
                            new SearchResponse.Price(converted.getOrDefault(p, p.amount()), target), p.quoteId()))
                    .sorted(Comparator.comparing((SearchResponse.Result r) -> r.price().amount()))
                    .limit(properties.resultsPerKind())
                    .toList());
        }
        return byKind;
    }

    private static Map<String, Object> query(Object... keyValues) {
        Map<String, Object> query = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            query.put((String) keyValues[i], keyValues[i + 1]);
        }
        return query;
    }
}
