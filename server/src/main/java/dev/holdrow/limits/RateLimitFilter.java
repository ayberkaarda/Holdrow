package dev.holdrow.limits;

import dev.holdrow.web.Failures;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import java.util.function.Function;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

/** Refuses requests of clients who send too many. */
public class RateLimitFilter extends OncePerRequestFilter {

    private final Function<HttpServletRequest, Duration> limit;
    private final JsonMapper json;

    /** @param limit says how long the client has to wait, or zero if the request is allowed */
    public RateLimitFilter(Function<HttpServletRequest, Duration> limit, JsonMapper json) {
        this.limit = limit;
        this.json = json;
    }

    /** There are two of them in one chain. */
    @Override
    protected String getAlreadyFilteredAttributeName() {
        return RateLimitFilter.class.getName() + System.identityHashCode(this);
    }

    /** The payment provider calls for many customers, and its signature is checked. It never sends an access token. */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return request.getRequestURI().equals("/v1/payment-callbacks")
                && request.getHeader(HttpHeaders.AUTHORIZATION) == null;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Duration wait = limit.apply(request);
        if (wait.isZero()) {
            chain.doFilter(request, response);
            return;
        }
        response.setHeader(
                HttpHeaders.RETRY_AFTER, String.valueOf(wait.plusMillis(999).toSeconds()));
        Failures.write(
                json,
                response,
                HttpStatus.TOO_MANY_REQUESTS,
                "rate_limited",
                "Too many requests. Nothing was changed, try again later.");
    }
}
