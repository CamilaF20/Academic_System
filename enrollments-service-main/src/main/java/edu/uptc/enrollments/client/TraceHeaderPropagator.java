package edu.uptc.enrollments.client;

import org.springframework.http.HttpHeaders;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

final class TraceHeaderPropagator {

    static final String TRACE_HEADER = "x-trace-id";

    private TraceHeaderPropagator() {
    }

    static void applyCurrentTraceId(HttpHeaders headers) {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (!(attributes instanceof ServletRequestAttributes servletAttributes)) {
            return;
        }
        String traceId = servletAttributes.getRequest().getHeader(TRACE_HEADER);
        if (traceId != null && !traceId.isBlank()) {
            headers.set(TRACE_HEADER, traceId);
        }
    }
}
