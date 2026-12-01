package co.edu.uptc.auth.logging; // e.g. edu.uptc.enrollments.logging

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingRequestWrapper;

import java.io.IOException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Prints one JSON line per request so the data lake collector can turn it into Parquet.
 *
 * <p>The raw body is logged here on purpose: the collector applies the redaction policy.
 * Bodies of authentication endpoints are never logged, because what is never written cannot leak.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestLogFilter extends OncePerRequestFilter {

    /** Controllers may set this attribute when the caller is only known after the request is handled (login). */
    public static final String USER_ID_ATTRIBUTE = "logUserId";

    private static final Logger log = LoggerFactory.getLogger(RequestLogFilter.class);
    private static final String TRACE_HEADER = "x-trace-id";
    private static final String USER_HEADER = "X-User-Username";
    private static final String ROLE_HEADER = "X-User-Role";
    private static final String IDEMPOTENCY_HEADER = "Idempotency-Key";
    private static final String ERROR_TYPE_ATTRIBUTE = "errorType";
    private static final String AUTH_PATH_PREFIX = "/api/auth/";
    private static final String NON_JSON_MARKER = "<no-json>";
    private static final int TRACE_ID_LENGTH = 16;
    private static final int BODY_CACHE_LIMIT_BYTES = 16 * 1024;

    private final ObjectMapper objectMapper;
    private final String serviceName;
    private final String instanceName;

    public RequestLogFilter(ObjectMapper objectMapper,
                            @Value("${spring.application.name}") String serviceName,
                            @Value("${HOSTNAME:local}") String instanceName) {
        this.objectMapper = objectMapper;
        this.serviceName = serviceName;
        this.instanceName = instanceName;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return request.getRequestURI().startsWith("/actuator");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        long startedAt = System.currentTimeMillis();
        String traceId = resolveTraceId(request);
        response.setHeader(TRACE_HEADER, traceId);
        ContentCachingRequestWrapper wrapped = new ContentCachingRequestWrapper(request, BODY_CACHE_LIMIT_BYTES);
        try {
            chain.doFilter(wrapped, response);
        } finally {
            writeLogLine(wrapped, response, traceId, System.currentTimeMillis() - startedAt);
        }
    }

    private String resolveTraceId(HttpServletRequest request) {
        String incoming = request.getHeader(TRACE_HEADER);
        if (incoming != null && !incoming.isBlank()) {
            return incoming.trim();
        }
        return UUID.randomUUID().toString().replace("-", "").substring(0, TRACE_ID_LENGTH);
    }

    private void writeLogLine(ContentCachingRequestWrapper request, HttpServletResponse response,
                              String traceId, long latencyMillis) {
        try { // a logging failure must never break the request
            // Plain stdout on purpose: the container log collector reads exactly one JSON object per line.
            System.out.println(objectMapper.writeValueAsString(
                    buildRecord(request, response, traceId, latencyMillis)));
        } catch (Exception ex) {
            log.warn("Could not write request log line: {}", ex.getClass().getSimpleName());
        }
    }

    private Map<String, Object> buildRecord(ContentCachingRequestWrapper request, HttpServletResponse response,
                                            String traceId, long latencyMillis) {
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("ts", Instant.now().truncatedTo(ChronoUnit.MILLIS).toString());
        record.put("service", serviceName);
        record.put("instance", instanceName);
        record.put("trace_id", traceId);
        record.put("method", request.getMethod());
        record.put("path", request.getRequestURI());
        record.put("query", request.getQueryString());
        record.put("status", response.getStatus());
        record.put("latency_ms", latencyMillis);
        record.put("user_id", resolveUserId(request));
        record.put("role", emptyToNull(request.getHeader(ROLE_HEADER)));
        record.put("idempotency_key", request.getHeader(IDEMPOTENCY_HEADER));
        record.put("error_type", request.getAttribute(ERROR_TYPE_ATTRIBUTE));
        record.put("request_body", readBody(request));
        return record;
    }

    private String resolveUserId(HttpServletRequest request) {
        Object fromController = request.getAttribute(USER_ID_ATTRIBUTE);
        if (fromController != null) {
            return fromController.toString();
        }
        return emptyToNull(request.getHeader(USER_HEADER));
    }

    private Object readBody(ContentCachingRequestWrapper request) {
        if (request.getRequestURI().startsWith(AUTH_PATH_PREFIX)) {
            return null;
        }
        String contentType = request.getContentType();
        if (contentType == null) {
            return null;
        }
        if (!contentType.toLowerCase().contains("json")) {
            return NON_JSON_MARKER;
        }
        byte[] content = request.getContentAsByteArray();
        if (content.length == 0) {
            return null;
        }
        try {
            return objectMapper.readValue(content, Object.class);
        } catch (IOException ex) {
            return NON_JSON_MARKER;
        }
    }

    private String emptyToNull(String value) {
        return (value == null || value.isBlank()) ? null : value;
    }
}
