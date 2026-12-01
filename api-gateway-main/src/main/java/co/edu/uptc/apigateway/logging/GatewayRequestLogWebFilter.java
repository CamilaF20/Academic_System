package co.edu.uptc.apigateway.logging;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Creates the trace id for every request, forwards it to the modules in the {@code x-trace-id}
 * header and prints one JSON line per request for the data lake collector.
 *
 * <p>The Gateway does not log request bodies: reading them in WebFlux means buffering the stream,
 * and each module already logs the body it receives.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class GatewayRequestLogWebFilter implements WebFilter {

    /** Set by the authentication filter once the JWT is validated. */
    public static final String USER_ID_ATTRIBUTE = "logUserId";
    public static final String ROLE_ATTRIBUTE = "logRole";

    private static final Logger log = LoggerFactory.getLogger(GatewayRequestLogWebFilter.class);
    private static final String TRACE_HEADER = "x-trace-id";
    private static final String IDEMPOTENCY_HEADER = "Idempotency-Key";
    private static final String CACHE_HEADER = "X-Cache";
    private static final String SERVICE_NAME = "gateway";
    private static final String ACTUATOR_PREFIX = "/actuator";
    private static final int TRACE_ID_LENGTH = 16;
    private static final int DEFAULT_STATUS = 200;

    private final ObjectMapper objectMapper;
    private final String instanceName;

    public GatewayRequestLogWebFilter(ObjectMapper objectMapper, @Value("${HOSTNAME:local}") String instanceName) {
        this.objectMapper = objectMapper;
        this.instanceName = instanceName;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        if (exchange.getRequest().getPath().value().startsWith(ACTUATOR_PREFIX)) {
            return chain.filter(exchange);
        }
        long startedAt = System.currentTimeMillis();
        String traceId = resolveTraceId(exchange.getRequest());
        ServerHttpRequest tracedRequest = exchange.getRequest().mutate().header(TRACE_HEADER, traceId).build();

        // beforeCommit runs once the final status is known, even when an error handler produced it.
        exchange.getResponse().beforeCommit(() -> {
            exchange.getResponse().getHeaders().set(TRACE_HEADER, traceId);
            writeLogLine(exchange, traceId, System.currentTimeMillis() - startedAt);
            return Mono.empty();
        });
        return chain.filter(exchange.mutate().request(tracedRequest).build())
                .contextWrite(context -> context.put(TraceContext.TRACE_ID_KEY, traceId));    }

    private String resolveTraceId(ServerHttpRequest request) {
        String incoming = request.getHeaders().getFirst(TRACE_HEADER);
        if (incoming != null && !incoming.isBlank()) {
            return incoming.trim();
        }
        return UUID.randomUUID().toString().replace("-", "").substring(0, TRACE_ID_LENGTH);
    }

    private void writeLogLine(ServerWebExchange exchange, String traceId, long latencyMillis) {
        try { // a logging failure must never break the request
            // Plain stdout on purpose: the container log collector reads exactly one JSON object per line.
            System.out.println(objectMapper.writeValueAsString(buildRecord(exchange, traceId, latencyMillis)));
        } catch (Exception ex) {
            log.warn("Could not write request log line: {}", ex.getClass().getSimpleName());
        }
    }

    private Map<String, Object> buildRecord(ServerWebExchange exchange, String traceId, long latencyMillis) {
        ServerHttpRequest request = exchange.getRequest();
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("ts", Instant.now().truncatedTo(ChronoUnit.MILLIS).toString());
        record.put("service", SERVICE_NAME);
        record.put("instance", instanceName);
        record.put("trace_id", traceId);
        record.put("method", request.getMethod().name());
        record.put("path", request.getPath().value());
        record.put("query", request.getURI().getRawQuery());
        record.put("status", resolveStatus(exchange));
        record.put("latency_ms", latencyMillis);
        record.put("user_id", exchange.getAttribute(USER_ID_ATTRIBUTE));
        record.put("role", exchange.getAttribute(ROLE_ATTRIBUTE));
        record.put("idempotency_key", request.getHeaders().getFirst(IDEMPOTENCY_HEADER));
        record.put("error_type", null);
        record.put("request_body", null);
        addCacheOutcome(record, exchange.getResponse().getHeaders());
        return record;
    }

    private int resolveStatus(ServerWebExchange exchange) {
        return exchange.getResponse().getStatusCode() != null
                ? exchange.getResponse().getStatusCode().value()
                : DEFAULT_STATUS;
    }

    /** The collector reads the cache outcome (HIT/MISS) from {@code response_body.cache}. */
    private void addCacheOutcome(Map<String, Object> record, HttpHeaders responseHeaders) {
        String cacheOutcome = responseHeaders.getFirst(CACHE_HEADER);
        if (cacheOutcome != null) {
            record.put("response_body", Map.of("cache", cacheOutcome));
        }
    }
}
