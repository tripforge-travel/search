package travel.tripforge.search.search;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Locale;

/**
 * "London → New York, 12–19 March, 1 room, a car": origin LON, destination NYC, departDate 2027-03-12,
 * returnDate 2027-03-19, rooms 1, car true. Hotels and cars are searched at the destination for the stay;
 * without a returnDate the stay is one night / one day.
 *
 * @param customerId  the signed-in customer (for loyalty prices); optional
 * @param currency    the customer's currency (default USD)
 * @param travellers  seats per flight (default 1)
 * @param flights     search flights (default true); return flights too when returnDate is set
 * @param rooms       hotel rooms; 0 = no hotel search (default 0)
 * @param car         search rental cars (default false)
 */
public record SearchRequest(
        String customerId,
        @Pattern(regexp = "[A-Za-z]{3}") String currency,
        @NotNull @Pattern(regexp = "[A-Za-z]{3}") String origin,
        @NotNull @Pattern(regexp = "[A-Za-z]{3}") String destination,
        @NotNull LocalDate departDate,
        LocalDate returnDate,
        @Min(1) @Max(9) Integer travellers,
        Boolean flights,
        @Min(0) @Max(9) Integer rooms,
        Boolean car) {

    public static final int MAX_STAY = 30;

    /** The same search with defaults applied and codes upper-cased; also the recent-search key. */
    public SearchRequest normalised() {
        if (returnDate != null) {
            long nights = ChronoUnit.DAYS.between(departDate, returnDate);
            if (nights < 1 || nights > MAX_STAY) {
                throw new IllegalArgumentException("returnDate must be 1 to " + MAX_STAY + " days after departDate");
            }
        }
        return new SearchRequest(
                customerId == null || customerId.isBlank() ? null : customerId,
                currency == null ? "USD" : currency.toUpperCase(Locale.ROOT),
                origin.toUpperCase(Locale.ROOT),
                destination.toUpperCase(Locale.ROOT),
                departDate,
                returnDate,
                travellers == null ? 1 : travellers,
                flights == null || flights,
                rooms == null ? 0 : rooms,
                car != null && car);
    }

    /** The last day of the stay (exclusive): returnDate, or the day after departDate. */
    public LocalDate stayEnd() {
        return returnDate != null ? returnDate : departDate.plusDays(1);
    }

    public int stayDays() {
        return (int) ChronoUnit.DAYS.between(departDate, stayEnd());
    }
}
