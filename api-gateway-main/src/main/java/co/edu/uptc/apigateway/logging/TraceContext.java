package co.edu.uptc.apigateway.logging;

import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ExchangeFilterFunction;
import reactor.core.publisher.Mono;

public final class TraceContext {

    public static final String TRACE_ID_KEY = "traceId";
    private static final String TRACE_HEADER = "x-trace-id";

    private TraceContext() {
    }

    /** Copies the current request's trace id into every outgoing WebClient call. */
    public static ExchangeFilterFunction forwardTraceId() {
        return (request, next) -> Mono.deferContextual(context -> {
            ClientRequest traced = context.<String>getOrEmpty(TRACE_ID_KEY)
                    .map(id -> ClientRequest.from(request).header(TRACE_HEADER, id).build())
                    .orElse(request);
            return next.exchange(traced);
        });
    }
}