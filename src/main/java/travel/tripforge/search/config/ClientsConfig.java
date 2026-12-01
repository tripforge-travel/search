package travel.tripforge.search.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.retry.annotation.EnableRetry;
import org.springframework.web.client.RestClient;
import travel.tripforge.search.clients.InventoryClient;
import travel.tripforge.search.search.Inventories;

import java.time.Clock;

@Configuration
@EnableRetry
public class ClientsConfig {

    @Bean
    Inventories inventories(RestClient.Builder builder,
                            @Value("${clients.flights-url}") String flightsUrl,
                            @Value("${clients.hotels-url}") String hotelsUrl,
                            @Value("${clients.cars-url}") String carsUrl) {
        return new Inventories(
                new InventoryClient("flights", builder.clone().baseUrl(flightsUrl).build()),
                new InventoryClient("hotels", builder.clone().baseUrl(hotelsUrl).build()),
                new InventoryClient("cars", builder.clone().baseUrl(carsUrl).build()));
    }

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
