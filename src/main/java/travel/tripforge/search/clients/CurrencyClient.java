package travel.tripforge.search.clients;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.util.List;

/** {@code POST /convert} on currency: many amounts into one currency in one call. */
@Component
public class CurrencyClient {

    private final RestClient http;

    public CurrencyClient(RestClient.Builder builder, @Value("${clients.currency-url}") String baseUrl) {
        this.http = builder.baseUrl(baseUrl).build();
    }

    public record Amount(String currency, BigDecimal amount) {
    }

    record ConvertRequest(String to, List<Amount> amounts) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ConvertResponse(String to, List<Result> results) {
        @JsonIgnoreProperties(ignoreUnknown = true)
        record Result(BigDecimal converted) {
        }
    }

    /** The converted amounts, in the order given. */
    public List<BigDecimal> convert(String to, List<Amount> amounts) {
        ConvertResponse response = http.post().uri("/convert").body(new ConvertRequest(to, amounts))
                .retrieve().body(ConvertResponse.class);
        if (response == null || response.results() == null || response.results().size() != amounts.size()) {
            throw new IllegalStateException("currency returned an incomplete conversion");
        }
        return response.results().stream().map(ConvertResponse.Result::converted).toList();
    }
}
