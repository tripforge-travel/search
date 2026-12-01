package travel.tripforge.search.search;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Optional;

/**
 * Recent searches in Redis: {@code search:recent:<sha-256 of the normalised request>}, kept for
 * {@code search.recent-ttl}. The key includes the customer, since prices depend on their loyalty tier.
 * The store is an optimisation: if Redis fails, the search runs without it.
 */
@Component
public class RecentSearchStore {

    static final String PREFIX = "search:recent:";
    private static final Logger log = LoggerFactory.getLogger(RecentSearchStore.class);

    private final StringRedisTemplate redis;
    private final ObjectMapper mapper;

    public RecentSearchStore(StringRedisTemplate redis, ObjectMapper mapper) {
        this.redis = redis;
        this.mapper = mapper;
    }

    public Optional<SearchResponse> find(SearchRequest normalised) {
        try {
            String json = redis.opsForValue().get(key(normalised));
            return json == null ? Optional.empty() : Optional.of(mapper.readValue(json, SearchResponse.class));
        } catch (DataAccessException | JsonProcessingException e) {
            log.warn("Recent-search lookup failed: {}", e.getMessage());
            return Optional.empty();
        }
    }

    public void save(SearchRequest normalised, SearchResponse response, Duration ttl) {
        try {
            redis.opsForValue().set(key(normalised), mapper.writeValueAsString(response), ttl);
        } catch (DataAccessException | JsonProcessingException e) {
            log.warn("Recent-search save failed: {}", e.getMessage());
        }
    }

    String key(SearchRequest normalised) {
        try {
            byte[] json = mapper.writeValueAsBytes(normalised);
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(json);
            return PREFIX + HexFormat.of().formatHex(digest);
        } catch (JsonProcessingException | NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
