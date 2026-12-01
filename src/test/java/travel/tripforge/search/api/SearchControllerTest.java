package travel.tripforge.search.api;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.client.ResourceAccessException;
import travel.tripforge.search.search.SearchRequest;
import travel.tripforge.search.search.SearchResponse;
import travel.tripforge.search.search.SearchService;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(SearchController.class)
class SearchControllerTest {

    private static final String BODY = """
            {"customerId":"c-1","currency":"EUR","origin":"LON","destination":"NYC",
             "departDate":"2027-03-12","returnDate":"2027-03-19","rooms":1,"car":true}""";

    @Autowired
    MockMvc mvc;
    @MockBean
    SearchService search;

    @Test
    void searches() throws Exception {
        SearchRequest expected = new SearchRequest("c-1", "EUR", "LON", "NYC", LocalDate.of(2027, 3, 12),
                LocalDate.of(2027, 3, 19), null, null, 1, true);
        when(search.search(expected)).thenReturn(new SearchResponse(UUID.randomUUID(), "EUR",
                List.of(), List.of(), List.of(), List.of(), List.of(), false, Instant.parse("2027-03-01T10:00:00Z")));

        mvc.perform(post("/search").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currency").value("EUR"))
                .andExpect(jsonPath("$.cached").value(false))
                .andExpect(jsonPath("$.flights").isArray());
    }

    @Test
    void missingOriginOrBadCodeIsABadRequest() throws Exception {
        mvc.perform(post("/search").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"destination\":\"NYC\",\"departDate\":\"2027-03-12\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/search").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"origin\":\"London\",\"destination\":\"NYC\",\"departDate\":\"2027-03-12\"}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(search);
    }

    @Test
    void invalidDatesAreABadRequest() throws Exception {
        when(search.search(any())).thenThrow(new IllegalArgumentException("returnDate must be after departDate"));

        mvc.perform(post("/search").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isBadRequest());
    }

    @Test
    void allKindsDownIsABadGateway() throws Exception {
        when(search.search(any())).thenThrow(new SearchService.SearchUnavailable("flights unavailable"));

        mvc.perform(post("/search").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isBadGateway());
    }

    @Test
    void currencyDownIsABadGateway() throws Exception {
        when(search.search(any())).thenThrow(new ResourceAccessException("currency: connection refused"));

        mvc.perform(post("/search").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isBadGateway());
    }
}
