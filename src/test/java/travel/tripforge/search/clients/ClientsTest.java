package travel.tripforge.search.clients;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class ClientsTest {

    @Test
    void inventoryClientSendsTheQueryAsParameters() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://flights.test");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("http://flights.test/items?origin=LON&destination=NYC&date=2027-03-12&limit=50"))
                .andRespond(withSuccess("[{\"id\":\"FL1\",\"fare\":310.50,\"currency\":\"GBP\"}]", MediaType.APPLICATION_JSON));
        InventoryClient client = new InventoryClient("flights", builder.build());
        Map<String, Object> query = new LinkedHashMap<>();
        query.put("origin", "LON");
        query.put("destination", "NYC");
        query.put("date", LocalDate.of(2027, 3, 12));
        query.put("limit", 50);

        var items = client.find(query);

        assertThat(items).hasSize(1);
        assertThat(items.get(0).path("fare").decimalValue()).isEqualByComparingTo("310.50");
        server.verify();
    }

    @Test
    void pricingClientPostsOneQuoteForManyItems() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("http://pricing.test/quotes")).andExpect(method(HttpMethod.POST))
                .andExpect(content().json("""
                        {"customerId":"c-1","items":[{"type":"FLIGHT","itemId":"FL1","fare":310.50,"currency":"GBP","units":2}]}"""))
                .andRespond(withSuccess("""
                        {"id":"7d1f9a52-1c3e-4b8e-9d5f-0a6b2c4e8f10","currency":"USD","tier":"GOLD",
                         "lines":[{"itemId":"FL1","units":2,"total":822.38}],"total":822.38}""", MediaType.APPLICATION_JSON));
        PricingClient client = new PricingClient(builder, "http://pricing.test");

        PricingClient.Quote quote = client.quote("c-1",
                List.of(new PricingClient.Item("FLIGHT", "FL1", new BigDecimal("310.50"), "GBP", 2)));

        assertThat(quote.currency()).isEqualTo("USD");
        assertThat(quote.lines().get(0).total()).isEqualByComparingTo("822.38");
    }

    @Test
    void currencyClientConvertsManyAmountsInOneCall() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("http://currency.test/convert"))
                .andExpect(content().json("{\"to\":\"EUR\",\"amounts\":[{\"currency\":\"USD\",\"amount\":100}]}"))
                .andRespond(withSuccess("""
                        {"to":"EUR","results":[{"currency":"USD","amount":100,"rate":0.92,"converted":92.00}]}""",
                        MediaType.APPLICATION_JSON));
        CurrencyClient client = new CurrencyClient(builder, "http://currency.test");

        assertThat(client.convert("EUR", List.of(new CurrencyClient.Amount("USD", new BigDecimal("100")))))
                .usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("92.00"));
    }

    @Test
    void currencyClientRejectsAnIncompleteAnswer() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("http://currency.test/convert"))
                .andRespond(withSuccess("{\"to\":\"EUR\",\"results\":[]}", MediaType.APPLICATION_JSON));
        CurrencyClient client = new CurrencyClient(builder, "http://currency.test");

        assertThatThrownBy(() -> client.convert("EUR", List.of(new CurrencyClient.Amount("USD", BigDecimal.TEN))))
                .isInstanceOf(IllegalStateException.class);
    }
}
