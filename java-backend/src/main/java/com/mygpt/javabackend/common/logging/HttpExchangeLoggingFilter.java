package com.mygpt.javabackend.common.logging;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingRequestWrapper;
import org.springframework.web.util.ContentCachingResponseWrapper;

/**
 * 记录系统 HTTP 入站请求和响应。
 * 这层日志用于还原“前端/调用方发了什么、后端返回了什么”，并通过 traceId 串联后续模型上游日志。
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class HttpExchangeLoggingFilter extends OncePerRequestFilter {

    public static final String TRACE_ID_ATTRIBUTE = "traceId";
    private static final String TRACE_ID_HEADER = "X-Trace-Id";

    private final LogPayloadSanitizer logPayloadSanitizer;

    public HttpExchangeLoggingFilter(LogPayloadSanitizer logPayloadSanitizer) {
        this.logPayloadSanitizer = logPayloadSanitizer;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return path.startsWith("/static/")
                || path.startsWith("/swagger-ui/")
                || path.startsWith("/v3/api-docs")
                || path.endsWith(".ico")
                || path.endsWith(".js")
                || path.endsWith(".css")
                || path.endsWith(".png")
                || path.endsWith(".jpg")
                || path.endsWith(".jpeg")
                || path.endsWith(".svg")
                || path.endsWith(".woff")
                || path.endsWith(".woff2");
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String traceId = resolveTraceId(request);
        request.setAttribute(TRACE_ID_ATTRIBUTE, traceId);
        response.setHeader(TRACE_ID_HEADER, traceId);
        MDC.put(TRACE_ID_ATTRIBUTE, traceId);

        Instant startedAt = Instant.now();
        ContentCachingRequestWrapper requestWrapper = new ContentCachingRequestWrapper(request);
        if (isStreamingCandidate(request)) {
            try {
                filterChain.doFilter(requestWrapper, response);
            } finally {
                long elapsedMs = Duration.between(startedAt, Instant.now()).toMillis();
                logRequest(requestWrapper, traceId);
                logStreamingCandidateResponse(response, traceId, elapsedMs);
                MDC.remove(TRACE_ID_ATTRIBUTE);
            }
            return;
        }

        ContentCachingResponseWrapper responseWrapper = new ContentCachingResponseWrapper(response);
        try {
            filterChain.doFilter(requestWrapper, responseWrapper);
        } finally {
            long elapsedMs = Duration.between(startedAt, Instant.now()).toMillis();
            logRequest(requestWrapper, traceId);
            logResponse(responseWrapper, traceId, elapsedMs);
            responseWrapper.copyBodyToResponse();
            MDC.remove(TRACE_ID_ATTRIBUTE);
        }
    }

    private boolean isStreamingCandidate(HttpServletRequest request) {
        return "/api/chat/completions".equals(request.getRequestURI());
    }

    private String resolveTraceId(HttpServletRequest request) {
        String existing = request.getHeader(TRACE_ID_HEADER);
        if (StringUtils.hasText(existing)) {
            return existing.trim();
        }
        return UUID.randomUUID().toString().replace("-", "");
    }

    private void logRequest(ContentCachingRequestWrapper request, String traceId) {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("type", "HTTP_REQUEST");
        event.put("traceId", traceId);
        event.put("method", request.getMethod());
        event.put("path", request.getRequestURI());
        event.put("query", request.getQueryString());
        event.put("remoteAddr", request.getRemoteAddr());
        event.put("headers", headers(request));
        event.put("body", requestBody(request));
        log.info("HTTP入站请求 {}", logPayloadSanitizer.toLogJson(event));
    }

    private void logResponse(ContentCachingResponseWrapper response, String traceId, long elapsedMs) {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("type", "HTTP_RESPONSE");
        event.put("traceId", traceId);
        event.put("status", response.getStatus());
        event.put("elapsedMs", elapsedMs);
        event.put("headers", responseHeaders(response));
        event.put("body", responseBody(response));
        log.info("HTTP响应返回 {}", logPayloadSanitizer.toLogJson(event));
    }

    private void logStreamingCandidateResponse(HttpServletResponse response, String traceId, long elapsedMs) {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("type", "HTTP_RESPONSE");
        event.put("traceId", traceId);
        event.put("status", response.getStatus());
        event.put("elapsedMs", elapsedMs);
        event.put("headers", responseHeaders(response));
        event.put("body", "[chat completion response body is logged by model gateway or omitted for SSE safety]");
        log.info("HTTP响应返回 {}", logPayloadSanitizer.toLogJson(event));
    }

    private Map<String, Object> headers(HttpServletRequest request) {
        Map<String, Object> headers = new LinkedHashMap<>();
        List<String> names = Collections.list(request.getHeaderNames());
        for (String name : names) {
            headers.put(name, Collections.list(request.getHeaders(name)));
        }
        return headers;
    }

    private Map<String, Object> responseHeaders(HttpServletResponse response) {
        Map<String, Object> headers = new LinkedHashMap<>();
        for (String name : response.getHeaderNames()) {
            headers.put(name, response.getHeaders(name));
        }
        return headers;
    }

    private Object requestBody(ContentCachingRequestWrapper request) {
        if (!isReadableContentType(request.getContentType())) {
            return bodySummary(request.getContentType(), request.getContentLengthLong());
        }
        byte[] bytes = request.getContentAsByteArray();
        if (bytes.length == 0) {
            return "";
        }
        return logPayloadSanitizer.sanitizeText(new String(bytes, charset(request.getCharacterEncoding())));
    }

    private Object responseBody(ContentCachingResponseWrapper response) {
        String contentType = response.getContentType();
        if (contentType != null && contentType.toLowerCase(Locale.ROOT).contains(MediaType.TEXT_EVENT_STREAM_VALUE)) {
            return "[SSE stream response omitted; see UPSTREAM_STREAM_EVENT logs for chunks]";
        }
        if (!isReadableContentType(contentType)) {
            return bodySummary(contentType, response.getContentSize());
        }
        byte[] bytes = response.getContentAsByteArray();
        if (bytes.length == 0) {
            return "";
        }
        return logPayloadSanitizer.sanitizeText(new String(bytes, charset(response.getCharacterEncoding())));
    }

    private boolean isReadableContentType(String contentType) {
        if (!StringUtils.hasText(contentType)) {
            return true;
        }
        String normalized = contentType.toLowerCase(Locale.ROOT);
        return normalized.contains("json")
                || normalized.startsWith("text/")
                || normalized.contains("xml")
                || normalized.contains("form-urlencoded");
    }

    private Charset charset(String characterEncoding) {
        if (!StringUtils.hasText(characterEncoding)) {
            return StandardCharsets.UTF_8;
        }
        try {
            return Charset.forName(characterEncoding);
        } catch (Exception ignored) {
            return StandardCharsets.UTF_8;
        }
    }

    private Map<String, Object> bodySummary(String contentType, long length) {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("contentType", contentType);
        summary.put("length", length);
        summary.put("omitted", true);
        return summary;
    }
}
