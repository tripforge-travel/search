package travel.tripforge.search.search;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.web.client.ResourceAccessException;
import travel.tripforge.search.clients.CurrencyClient;
import travel.tripforge.search.clients.InventoryClient;
import travel.tripforge.search.clients.PricingClient;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SearchServiceTest {

    private static final Instant NOW = Instant.parse("2027-03-01T10:00:00Z");
    private static final LocalDate DEPART = LocalDate.of(2027, 3, 12);
    private static final LocalDate RETURN = LocalDate.of(2027, 3, 19);
    private static final ObjectMapper JSON = new ObjectMapper();

    private final InventoryClient flights = mock(InventoryClient.class);
    private final InventoryClient hotels = mock(InventoryClient.class);
    private final InventoryClient cars = mock(InventoryClient.class);
    private final PricingClient pricing = mock(PricingClient.class);
    private final CurrencyClient currency = mock(CurrencyClient.class);
    private final RecentSearchStore recent = mock(RecentSearchStore.class);
    private SearchService service;

    @BeforeEach
    void setUp() {
        service = new SearchService(new Inventories(flights, hotels, cars), pricing, currency, recent,
                new SearchProperties(2, 50, Duration.ofMinutes(5)), Executors.newFixedThreadPool(4),
                Clock.fixed(NOW, ZoneOffset.UTC));
        when(recent.find(any())).thenReturn(Optional.empty());
        // pricing: total = fare × units, in USD
        when(pricing.quote(any(), anyList())).thenAnswer(inv -> {
            List<PricingClient.Item> items = inv.getArgument(1);
            return new PricingClient.Quote(UUID.randomUUID(), "USD", items.stream()
                    .map(i -> new PricingClient.Quote.Line(i.itemId(), i.fare().multiply(BigDecimal.valueOf(i.units()))))
                    .toList());
        });
        // currency: 1 USD = 0.5 EUR
        when(currency.convert(eq("EUR"), anyList())).thenAnswer(inv -> {
            List<CurrencyClient.Amount> amounts = inv.getArgument(1);
            return amounts.stream().map(a -> a.amount().multiply(new BigDecimal("0.5"))).toList();
        });
    }

    private static JsonNode item(String id, String fare, String currency) {
        return JSON.createObjectNode().put("id", id).put("fare", new BigDecimal(fare)).put("currency", currency);
    }

    private static SearchRequest trip(String currency) {
        return new SearchRequest("c-1", currency, "lon", "nyc", DEPART, RETURN, 2, null, 1, true);
    }

    @Test
    void fansOutPricesConvertsSortsAndKeepsTheFirstN() {
        when(flights.find(anyMap())).thenAnswer(inv -> {
            Map<String, Object> q = inv.getArgument(0);
            return q.get("origin").equals("LON")
                    ? List.of(item("FL1", "300", "GBP"), item("FL2", "100", "GBP"), item("FL3", "200", "GBP"))
                    : List.of(item("FL9", "250", "USD"));
        });
        when(hotels.find(anyMap())).thenReturn(List.of(item("HT1", "150", "USD"), item("HT2", "90", "USD")));
        when(cars.find(anyMap())).thenReturn(List.of(item("CR1", "40", "USD")));

        SearchResponse response = service.search(trip("eur"));

        assertThat(response.currency()).isEqualTo("EUR");
        assertThat(response.cached()).isFalse();
        assertThat(response.warnings()).isEmpty();
        // 2 travellers: FL2 = 100 × 2 = 200 USD = 100 EUR; FL1 is cut by results-per-kind = 2
        assertThat(response.flights()).extracting(SearchResponse.Result::id).containsExactly("FL2", "FL3");
        assertThat(response.flights().get(0).price().amount()).isEqualByComparingTo("100");
        assertThat(response.flights().get(0).price().currency()).isEqualTo("EUR");
        assertThat(response.returnFlights()).extracting(SearchResponse.Result::id).containsExactly("FL9");
        // 1 room × 7 nights; a car for 7 days
        assertThat(response.hotels()).extracting(SearchResponse.Result::id).containsExactly("HT2", "HT1");
        assertThat(response.hotels().get(0).price().amount()).isEqualByComparingTo("315");
        assertThat(response.cars().get(0).price().amount()).isEqualByComparingTo("140");
        verify(recent).save(any(), eq(response), eq(Duration.ofMinutes(5)));
    }

    @Test
    void asksEachInventoryForTheRightItems() {
        when(flights.find(anyMap())).thenReturn(List.of());
        when(hotels.find(anyMap())).thenReturn(List.of());
        when(cars.find(anyMap())).thenReturn(List.of());

        service.search(trip("USD"));

        verify(flights).find(Map.of("origin", "LON", "destination", "NYC", "date", DEPART, "passengers", 2, "limit", 50));
        verify(flights).find(Map.of("origin", "NYC", "destination", "LON", "date", RETURN, "passengers", 2, "limit", 50));
        verify(hotels).find(Map.of("city", "NYC", "checkIn", DEPART, "checkOut", RETURN, "rooms", 1, "limit", 50));
        verify(cars).find(Map.of("city", "NYC", "pickupDate", DEPART, "dropoffDate", RETURN, "limit", 50));
        verifyNoInteractions(pricing);
    }

    @Test
    void sendsOneQuotePerKindWithTheCustomer() {
        when(flights.find(anyMap())).thenReturn(List.of(item("FL1", "300", "GBP")));
        when(hotels.find(anyMap())).thenReturn(List.of());
        when(cars.find(anyMap())).thenReturn(List.of());

        service.search(trip("USD"));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<PricingClient.Item>> items = ArgumentCaptor.forClass(List.class);
        verify(pricing, org.mockito.Mockito.times(2)).quote(eq("c-1"), items.capture());
        assertThat(items.getValue()).containsExactly(new PricingClient.Item("FLIGHT", "FL1", new BigDecimal("300"), "GBP", 2));
    }

    @Test
    void answersARepeatFromTheRecentSearchStore() {
        SearchResponse earlier = new SearchResponse(UUID.randomUUID(), "EUR", List.of(), List.of(), List.of(), List.of(),
                List.of(), false, NOW.minusSeconds(60));
        when(recent.find(trip("EUR").normalised())).thenReturn(Optional.of(earlier));

        SearchResponse response = service.search(trip("EUR"));

        assertThat(response.cached()).isTrue();
        assertThat(response.searchId()).isEqualTo(earlier.searchId());
        verifyNoInteractions(flights, hotels, cars, pricing, currency);
    }

    @Test
    void aFailingKindComesBackEmptyWithAWarningAndIsNotStored() {
        when(flights.find(anyMap())).thenReturn(List.of(item("FL1", "100", "USD")));
        when(hotels.find(anyMap())).thenThrow(new ResourceAccessException("hotels: connection refused"));
        when(cars.find(anyMap())).thenReturn(List.of(item("CR1", "40", "USD")));

        SearchResponse response = service.search(trip("USD"));

        assertThat(response.hotels()).isEmpty();
        assertThat(response.warnings()).containsExactly("hotels unavailable");
        assertThat(response.flights()).hasSize(1);
        assertThat(response.cars()).hasSize(1);
        verify(recent, never()).save(any(), any(), any());
    }

    @Test
    void aPricingFailureIsAWarningForThatKind() {
        when(flights.find(anyMap())).thenReturn(List.of());
        when(hotels.find(anyMap())).thenReturn(List.of(item("HT1", "150", "USD")));
        when(cars.find(anyMap())).thenReturn(List.of());
        when(pricing.quote(any(), anyList())).thenThrow(new ResourceAccessException("pricing: read timed out"));

        SearchResponse response = service.search(trip("USD"));

        assertThat(response.warnings()).containsExactly("hotels unavailable");
    }

    @Test
    void failsWhenEveryKindFails() {
        when(flights.find(anyMap())).thenThrow(new ResourceAccessException("down"));
        when(hotels.find(anyMap())).thenThrow(new ResourceAccessException("down"));
        when(cars.find(anyMap())).thenThrow(new ResourceAccessException("down"));

        assertThatThrownBy(() -> service.search(trip("USD"))).isInstanceOf(SearchService.SearchUnavailable.class);
    }

    @Test
    void doesNotCallCurrencyWhenPricesAreAlreadyInTheCustomersCurrency() {
        when(flights.find(anyMap())).thenReturn(List.of(item("FL1", "100", "USD")));

        SearchResponse response = service.search(new SearchRequest(null, null, "LON", "NYC", DEPART, null, null, null, null, null));

        assertThat(response.currency()).isEqualTo("USD");
        assertThat(response.flights()).hasSize(1);
        verify(currency, never()).convert(anyString(), anyList());
        verifyNoInteractions(hotels, cars);
    }

    @Test
    void oneWaySearchWithoutReturnDateLooksForOneNightAndNoReturnFlights() {
        when(flights.find(anyMap())).thenReturn(List.of());
        when(hotels.find(anyMap())).thenReturn(List.of());

        SearchResponse response = service.search(new SearchRequest(null, "USD", "LON", "NYC", DEPART, null, 1, true, 2, false));

        assertThat(response.returnFlights()).isEmpty();
        verify(hotels).find(Map.of("city", "NYC", "checkIn", DEPART, "checkOut", DEPART.plusDays(1), "rooms", 2, "limit", 50));
        verifyNoInteractions(cars);
    }

    @Test
    void rejectsASearchForNothing() {
        assertThatThrownBy(() -> service.search(new SearchRequest(null, "USD", "LON", "NYC", DEPART, null, 1, false, 0, false)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsAReturnBeforeDeparture() {
        assertThatThrownBy(() -> service.search(new SearchRequest(null, "USD", "LON", "NYC", DEPART, DEPART.minusDays(1), 1, true, 0, false)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
