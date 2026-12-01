package travel.tripforge.search.search;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RecentSearchStoreTest {

    @SuppressWarnings("unchecked")
    private final ValueOperations<String, String> values = mock(ValueOperations.class);
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private final RecentSearchStore store = new RecentSearchStore(redis, mapper);

    private static SearchRequest request(String customerId, String origin) {
        return new SearchRequest(customerId, "eur", origin, "NYC", LocalDate.of(2027, 3, 12),
                LocalDate.of(2027, 3, 19), 1, null, 1, true).normalised();
    }

    @Test
    void theSameSearchHasTheSameKeyAndADifferentCustomerOrRouteDoesNot() {
        assertThat(store.key(request("c-1", "lon"))).isEqualTo(store.key(request("c-1", "LON")))
                .startsWith("search:recent:");
        assertThat(store.key(request("c-1", "LON"))).isNotEqualTo(store.key(request("c-2", "LON")));
        assertThat(store.key(request("c-1", "LON"))).isNotEqualTo(store.key(request("c-1", "PAR")));
    }

    @Test
    void savesWithTtlAndReadsBack() {
        when(redis.opsForValue()).thenReturn(values);
        SearchRequest q = request("c-1", "LON");
        SearchResponse response = new SearchResponse(UUID.randomUUID(), "EUR",
                List.of(new SearchResponse.Result("FL1", mapper.createObjectNode().put("id", "FL1"),
                        new SearchResponse.Price(new BigDecimal("100.00"), "EUR"), UUID.randomUUID())),
                List.of(), List.of(), List.of(), List.of(), false, Instant.parse("2027-03-01T10:00:00Z"));

        store.save(q, response, Duration.ofMinutes(5));
        ArgumentCaptor<String> json = ArgumentCaptor.forClass(String.class);
        verify(values).set(eq(store.key(q)), json.capture(), eq(Duration.ofMinutes(5)));
        when(values.get(store.key(q))).thenReturn(json.getValue());

        assertThat(store.find(q)).contains(response);
    }

    @Test
    void aRedisFailureIsAMiss() {
        when(redis.opsForValue()).thenReturn(values);
        when(values.get(anyString())).thenThrow(new RedisConnectionFailureException("down"));

        assertThat(store.find(request("c-1", "LON"))).isEmpty();
    }
}
