package dev.holdrow.catalog;

import dev.holdrow.catalog.CreateEventRequest.NewCategory;
import dev.holdrow.catalog.CreateVenueRequest.NewSeat;
import dev.holdrow.domain.SaleWindow;
import dev.holdrow.web.ApiException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Venues, events and the seats that are on sale. */
@Repository
public class Catalog {

    /** One query: another one for each row would need a second connection, and many requests could block each other. */
    private static final String EVENT = """
            select e.*, v.name as venue_name, v.city, statement_timestamp() as now, r.per_minute, c.categories, c.amounts
              from event e join venue v on v.id = e.venue_id
              left join waiting_room r on r.event_id = e.id
             cross join lateral (select array_agg(name order by position) as categories,
                                        array_agg(amount_minor order by position) as amounts
                                   from price_category where event_id = e.id) c
            """;

    private static final Instant EARLIEST = Instant.parse("2000-01-01T00:00:00Z");
    private static final Instant LATEST = Instant.parse("2200-01-01T00:00:00Z");

    private final JdbcClient jdbc;

    Catalog(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public Venue add(CreateVenueRequest request) {
        List<NewSeat> seats = request.seats();
        Set<String> ids = new HashSet<>();
        Set<List<Object>> places = new HashSet<>();
        for (NewSeat seat : seats) {
            if (!ids.add(seat.id()) || !places.add(List.of(seat.section(), seat.row(), seat.number()))) {
                throw new ApiException(
                        HttpStatus.UNPROCESSABLE_CONTENT, "duplicate_seat", "Seat " + seat.id() + " exists twice.");
            }
        }
        UUID id = jdbc.sql("insert into venue (name, city) values (:name, :city) returning id")
                .param("name", request.name())
                .param("city", request.city())
                .query(UUID.class)
                .single();
        jdbc.sql("""
                        insert into seat (venue_id, id, section, row_label, number, x, y, angle)
                        select :venue, s.* from unnest(cast(:ids as text[]), cast(:sections as text[]),
                               cast(:rows as text[]), cast(:numbers as integer[]), cast(:xs as double precision[]),
                               cast(:ys as double precision[]), cast(:angles as double precision[])) s
                        """)
                .param("venue", id)
                .param("ids", column(seats, NewSeat::id).toArray(String[]::new))
                .param("sections", column(seats, NewSeat::section).toArray(String[]::new))
                .param("rows", column(seats, NewSeat::row).toArray(String[]::new))
                .param("numbers", column(seats, NewSeat::number).toArray(Integer[]::new))
                .param("xs", column(seats, NewSeat::x).toArray(Double[]::new))
                .param("ys", column(seats, NewSeat::y).toArray(Double[]::new))
                .param("angles", column(seats, NewSeat::angle).toArray(Double[]::new))
                .update();
        return new Venue(id, request.name(), request.city());
    }

    private static <T> List<T> column(List<NewSeat> seats, Function<NewSeat, T> value) {
        return seats.stream().map(value).toList();
    }

    @Transactional
    public Event add(CreateEventRequest request) {
        requireOrder(request);
        Map<String, String> categoryOf = new HashMap<>();
        Set<String> names = new HashSet<>();
        for (NewCategory category : request.categories()) {
            if (!names.add(category.name())) {
                throw refused("duplicate_category", "Category " + category.name() + " exists twice.");
            }
            for (String section : category.sections()) {
                if (categoryOf.put(section, category.name()) != null) {
                    throw refused("duplicate_section", "Section " + section + " has two prices.");
                }
            }
        }
        Set<String> known = new HashSet<>(jdbc.sql("select distinct section from seat where venue_id = :venue")
                .param("venue", request.venueId())
                .query(String.class)
                .list());
        if (known.isEmpty()) {
            throw ApiException.notFound("venue", request.venueId());
        }
        for (String section : categoryOf.keySet()) {
            if (!known.contains(section)) {
                throw refused("unknown_section", "The venue has no section " + section + ".");
            }
        }
        UUID id = jdbc.sql("""
                        insert into event (venue_id, name, doors_at, starts_at, sale_opens_at, sale_closes_at,
                                           seats_per_customer, hold_seconds, currency)
                        values (:venue, :name, :doors, :starts, :opens, :closes, :seats, :hold, :currency) returning id
                        """)
                .param("venue", request.venueId())
                .param("name", request.name())
                .param("doors", time(request.doorsAt()))
                .param("starts", time(request.startsAt()))
                .param("opens", time(request.saleOpensAt()))
                .param("closes", time(request.saleClosesAt()))
                .param("seats", request.seatsPerCustomer())
                .param("hold", request.holdSeconds())
                .param("currency", request.currency())
                .query(UUID.class)
                .single();
        if (request.admittedPerMinute() != null) {
            jdbc.sql("insert into waiting_room (event_id, per_minute, next_at) values (:event, :people, :opens)")
                    .param("event", id)
                    .param("people", request.admittedPerMinute())
                    .param("opens", time(request.saleOpensAt()))
                    .update();
        }
        int position = 0;
        for (NewCategory category : request.categories()) {
            jdbc.sql("""
                            insert into price_category (event_id, name, position, amount_minor)
                            values (:event, :name, :position, :amount)
                            """)
                    .param("event", id)
                    .param("name", category.name())
                    .param("position", ++position)
                    .param("amount", category.amountMinor())
                    .update();
            jdbc.sql("""
                            insert into event_seat (event_id, seat_id, venue_id, category)
                            select :event, id, venue_id, :category from seat
                             where venue_id = :venue and section = any(cast(:sections as text[]))
                            """)
                    .param("event", id)
                    .param("category", category.name())
                    .param("venue", request.venueId())
                    .param("sections", category.sections().toArray(String[]::new))
                    .update();
        }
        return event(id);
    }

    private static void requireOrder(CreateEventRequest request) {
        if (Stream.of(request.doorsAt(), request.startsAt(), request.saleOpensAt(), request.saleClosesAt())
                .anyMatch(time -> time.isBefore(EARLIEST) || time.isAfter(LATEST))) {
            throw refused("invalid_times", "All times must be between the years 2000 and 2200.");
        }
        if (request.doorsAt().isAfter(request.startsAt())) {
            throw refused("invalid_times", "The doors must open before the event starts.");
        }
        // As the database will see them, which knows microseconds.
        if (!time(request.saleOpensAt()).isBefore(time(request.saleClosesAt()))
                || request.saleClosesAt().isAfter(request.startsAt())) {
            throw refused("invalid_times", "The sale must open before it closes, and close before the event starts.");
        }
    }

    private static ApiException refused(String code, String detail) {
        return new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, code, detail);
    }

    public Event event(UUID id) {
        return events(jdbc.sql(EVENT + " where e.id = :id").param("id", id)).stream()
                .findFirst()
                .orElseThrow(() -> ApiException.notFound("event", id));
    }

    /** The next events that have not started. */
    List<Event> upcoming(int limit) {
        return events(jdbc.sql(EVENT + " where e.starts_at > now() order by e.starts_at, e.id limit :limit")
                .param("limit", limit));
    }

    private List<Event> events(JdbcClient.StatementSpec query) {
        return query.query((rs, row) -> event(rs)).list();
    }

    private static Event event(ResultSet rs) throws SQLException {
        Instant opens = instant(rs, "sale_opens_at");
        Instant closes = instant(rs, "sale_closes_at");
        return new Event(
                rs.getObject("id", UUID.class),
                rs.getString("name"),
                new Venue(rs.getObject("venue_id", UUID.class), rs.getString("venue_name"), rs.getString("city")),
                instant(rs, "doors_at"),
                instant(rs, "starts_at"),
                opens,
                closes,
                new SaleWindow(opens, closes).at(instant(rs, "now")),
                rs.getInt("seats_per_customer"),
                rs.getInt("hold_seconds"),
                rs.getString("currency"),
                rs.getObject("per_minute", Integer.class),
                categories(rs));
    }

    private static List<Event.Category> categories(ResultSet rs) throws SQLException {
        String[] names = (String[]) rs.getArray("categories").getArray();
        Long[] amounts = (Long[]) rs.getArray("amounts").getArray();
        return IntStream.range(0, names.length)
                .mapToObj(i -> new Event.Category(names[i], amounts[i]))
                .toList();
    }

    SeatMap seats(UUID event) {
        List<SeatMap.Seat> seats = jdbc.sql("""
                        select s.*, e.category from event_seat e join seat s on s.venue_id = e.venue_id and s.id = e.seat_id
                         where e.event_id = :event order by s.section, s.row_label, s.number
                        """)
                .param("event", event)
                .query((rs, row) -> new SeatMap.Seat(
                        rs.getString("id"),
                        rs.getString("section"),
                        rs.getString("row_label"),
                        rs.getInt("number"),
                        rs.getString("category"),
                        rs.getDouble("x"),
                        rs.getDouble("y"),
                        rs.getDouble("angle")))
                .list();
        if (seats.isEmpty()) {
            throw ApiException.notFound("event", event);
        }
        return new SeatMap(seats);
    }

    /** A hold that has ended no longer counts, also before its seats are marked as available again. */
    Availability availability(UUID event) {
        return jdbc.sql("""
                        select statement_timestamp() as now,
                               coalesce(array_agg(seat_id order by seat_id) filter (
                                   where state = 'HELD' and held_until > statement_timestamp()), '{}') as held,
                               coalesce(array_agg(seat_id order by seat_id) filter (where state = 'SOLD'), '{}') as sold
                          from event_seat where event_id = :event having count(*) > 0
                        """)
                .param("event", event)
                .query((rs, row) -> new Availability(instant(rs, "now"), texts(rs, "held"), texts(rs, "sold")))
                .optional()
                .orElseThrow(() -> ApiException.notFound("event", event));
    }

    private static List<String> texts(ResultSet rs, String column) throws SQLException {
        return List.of((String[]) rs.getArray(column).getArray());
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, OffsetDateTime.class).toInstant();
    }

    private static OffsetDateTime time(Instant instant) {
        return instant.truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
    }
}
