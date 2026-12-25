package com.ldo11.lab;

import com.fasterxml.jackson.core.JacksonException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Deterministic in-repo Payment Ledger API SUT with zero external DB dependencies.
 * Calls an upstream risk-scoring service URL (stubbed via WireMock in tests).
 */
public final class LedgerApiServer {

    public record Principal(String subject, String tenantId, Set<String> scopes) {}
    private record IdempotencyEntry(String fingerprint, int statusCode, String body) {}

    public static final String TOKEN_TENANT_A_WRITER = "lab-token-tenant-a-writer";
    public static final String TOKEN_TENANT_A_VIEWER = "lab-token-tenant-a-viewer";
    public static final String TOKEN_TENANT_B_WRITER = "lab-token-tenant-b-writer";

    private static final Map<String, Principal> TOKENS = Map.of(
        TOKEN_TENANT_A_WRITER, new Principal("svc-a-writer", "tenant-a", Set.of("payments:read", "payments:write")),
        TOKEN_TENANT_A_VIEWER, new Principal("svc-a-viewer", "tenant-a", Set.of("payments:read")),
        TOKEN_TENANT_B_WRITER, new Principal("svc-b-writer", "tenant-b", Set.of("payments:read", "payments:write"))
    );

    private static final Set<String> VALID_CURRENCIES = Set.of("USD", "EUR", "GBP");
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int MAX_BODY_BYTES = 16 * 1024;

    private final HttpServer server;
    private final HttpClient httpClient;
    private final String riskBaseUrl;
    private final Map<String, Map<String, Object>> payments = new ConcurrentHashMap<>();
    private final Map<String, IdempotencyEntry> idempotencyStore = new ConcurrentHashMap<>();
    private final AtomicInteger seq = new AtomicInteger(100);

    public LedgerApiServer(int port, String riskBaseUrl) throws IOException {
        this.riskBaseUrl = riskBaseUrl;
        this.httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(2))
            .build();
        this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        this.server.createContext("/api/", this::handle);
        resetState();
    }

    public void start() {
        server.start();
    }

    public void stop() {
        server.stop(0);
    }

    public int getPort() {
        return server.getAddress().getPort();
    }

    public String getBaseUrl() {
        return "http://127.0.0.1:" + getPort();
    }

    public synchronized void resetState() {
        payments.clear();
        idempotencyStore.clear();
        seq.set(100);
        // Deterministic seed records for pagination and cross-tenant checks
        seedPayment("pay-0001", "tenant-a", "rcp-1", 100.00, "USD", "SETTLED", "2026-01-01T00:00:01Z");
        seedPayment("pay-0002", "tenant-a", "rcp-2", 200.00, "USD", "SETTLED", "2026-01-01T00:00:02Z");
        seedPayment("pay-0003", "tenant-a", "rcp-3", 300.00, "EUR", "SETTLED", "2026-01-01T00:00:03Z");
        seedPayment("pay-0004", "tenant-a", "rcp-4", 400.00, "GBP", "SETTLED", "2026-01-01T00:00:04Z");
        seedPayment("pay-0005", "tenant-a", "rcp-5", 500.00, "USD", "SETTLED", "2026-01-01T00:00:05Z");
        seedPayment("pay-b001", "tenant-b", "rcp-b1", 750.00, "USD", "SETTLED", "2026-01-01T00:00:06Z");
    }

    private void seedPayment(String id, String tenantId, String recipientId, double amount, String currency, String status, String createdAt) {
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("id", id);
        record.put("tenantId", tenantId);
        record.put("recipientId", recipientId);
        record.put("amount", BigDecimal.valueOf(amount).setScale(2));
        record.put("currency", currency);
        record.put("status", status);
        record.put("createdAt", createdAt);
        payments.put(id, record);
    }

    private void handle(HttpExchange ex) throws IOException {
        try {
            String method = ex.getRequestMethod();
            URI uri = ex.getRequestURI();
            String path = uri.getPath();

            if ("GET".equals(method) && "/api/health".equals(path)) {
                sendJson(ex, 200, Map.of("status", "ok", "service", "ledger-api"));
                return;
            }
            if ("POST".equals(method) && "/api/test/reset".equals(path)) {
                resetState();
                sendJson(ex, 200, Map.of("status", "reset", "count", payments.size()));
                return;
            }

            if (path.startsWith("/api/v1/payments")) {
                Principal principal = authenticate(ex);
                if (principal == null) {
                    sendProblem(ex, 401, "https://errors.ldo11.dev/unauthorized", "Unauthorized",
                        "Valid bearer token is required.", path);
                    return;
                }

                if ("GET".equals(method) && "/api/v1/payments".equals(path)) {
                    handleListPayments(ex, principal, uri);
                    return;
                }
                if ("POST".equals(method) && "/api/v1/payments".equals(path)) {
                    handleCreatePayment(ex, principal, path);
                    return;
                }
                if ("GET".equals(method) && path.startsWith("/api/v1/payments/")) {
                    String id = path.substring("/api/v1/payments/".length());
                    handleGetPayment(ex, principal, id, path);
                    return;
                }
            }

            sendProblem(ex, 404, "https://errors.ldo11.dev/not-found", "Not Found",
                "Endpoint does not exist.", path);
        } catch (Exception unexpected) {
            sendProblem(ex, 500, "https://errors.ldo11.dev/internal", "Internal Server Error",
                "An unexpected error occurred.", ex.getRequestURI().getPath());
        }
    }

    private Principal authenticate(HttpExchange ex) {
        String auth = ex.getRequestHeaders().getFirst("Authorization");
        if (auth == null || !auth.startsWith("Bearer ")) {
            return null;
        }
        String token = auth.substring("Bearer ".length()).trim();
        return TOKENS.get(token);
    }

    private void handleListPayments(HttpExchange ex, Principal principal, URI uri) throws IOException {
        Map<String, String> query = parseQuery(uri.getRawQuery());
        int limit = 20;
        if (query.containsKey("limit")) {
            try {
                limit = Integer.parseInt(query.get("limit"));
            } catch (NumberFormatException e) {
                sendProblem(ex, 400, "https://errors.ldo11.dev/validation", "Invalid Limit",
                    "Query parameter 'limit' must be an integer between 1 and 50.", uri.getPath());
                return;
            }
            if (limit < 1 || limit > 50) {
                sendProblem(ex, 400, "https://errors.ldo11.dev/validation", "Invalid Limit",
                    "Query parameter 'limit' must be between 1 and 50.", uri.getPath());
                return;
            }
        }
        String cursor = query.getOrDefault("cursor", "");

        List<Map<String, Object>> tenantItems = payments.values().stream()
            .filter(p -> principal.tenantId().equals(p.get("tenantId")))
            .sorted(Comparator.comparing(p -> (String) p.get("id")))
            .toList();

        int startIdx = 0;
        if (!cursor.isBlank()) {
            boolean found = false;
            for (int i = 0; i < tenantItems.size(); i++) {
                if (cursor.equals(tenantItems.get(i).get("id"))) {
                    startIdx = i + 1;
                    found = true;
                    break;
                }
            }
            if (!found) {
                startIdx = tenantItems.size();
            }
        }

        int endIdx = Math.min(startIdx + limit, tenantItems.size());
        List<Map<String, Object>> pageItems = tenantItems.subList(startIdx, endIdx);
        String nextCursor = endIdx < tenantItems.size() && !pageItems.isEmpty()
            ? (String) pageItems.get(pageItems.size() - 1).get("id")
            : null;

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("items", pageItems);
        body.put("limit", limit);
        body.put("nextCursor", nextCursor);
        body.put("total", tenantItems.size());
        sendJson(ex, 200, body);
    }

    private void handleGetPayment(HttpExchange ex, Principal principal, String id, String path) throws IOException {
        Map<String, Object> record = payments.get(id);
        if (record == null) {
            sendProblem(ex, 404, "https://errors.ldo11.dev/not-found", "Payment Not Found",
                "Payment '" + id + "' was not found.", path);
            return;
        }
        if (!principal.tenantId().equals(record.get("tenantId"))) {
            sendProblem(ex, 403, "https://errors.ldo11.dev/forbidden", "Forbidden",
                "Caller is not authorized to access this resource.", path);
            return;
        }
        sendJson(ex, 200, record);
    }

    private void handleCreatePayment(HttpExchange ex, Principal principal, String path) throws IOException {
        if (!principal.scopes().contains("payments:write")) {
            sendProblem(ex, 403, "https://errors.ldo11.dev/forbidden", "Insufficient Scope",
                "Scope 'payments:write' is required.", path);
            return;
        }

        byte[] raw = readBodyLimited(ex.getRequestBody());
        if (raw == null) {
            sendProblem(ex, 413, "https://errors.ldo11.dev/payload-too-large", "Payload Too Large",
                "Request body exceeds 16KB limit.", path);
            return;
        }

        Map<String, Object> payload;
        try {
            payload = MAPPER.readValue(raw, new TypeReference<>() {});
        } catch (Exception e) {
            sendProblem(ex, 400, "https://errors.ldo11.dev/malformed-json", "Invalid JSON",
                "Request body must be valid JSON.", path);
            return;
        }

        String recipientId = payload.get("recipientId") instanceof String s ? s.trim() : "";
        String currency = payload.get("currency") instanceof String s ? s.trim().toUpperCase() : "";
        BigDecimal amount;
        try {
            amount = payload.get("amount") != null ? new BigDecimal(String.valueOf(payload.get("amount"))) : null;
        } catch (NumberFormatException e) {
            amount = null;
        }

        List<String> errors = new ArrayList<>();
        if (recipientId.isEmpty() || recipientId.length() > 64) {
            errors.add("recipientId must be 1..64 characters.");
        }
        if (!VALID_CURRENCIES.contains(currency)) {
            errors.add("currency must be one of USD, EUR, GBP.");
        }
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0 || amount.compareTo(new BigDecimal("100000")) > 0) {
            errors.add("amount must be greater than 0 and at most 100000.");
        }
        if (!errors.isEmpty()) {
            sendProblem(ex, 400, "https://errors.ldo11.dev/validation", "Validation Failed",
                String.join(" ", errors), path);
            return;
        }

        String idemKey = ex.getRequestHeaders().getFirst("Idempotency-Key");
        String scopedKey = (idemKey != null && !idemKey.isBlank()) ? principal.tenantId() + ":" + idemKey.trim() : null;
        String fingerprint = recipientId + "|" + currency + "|" + amount.stripTrailingZeros().toPlainString();

        if (scopedKey != null) {
            IdempotencyEntry existing = idempotencyStore.get(scopedKey);
            if (existing != null) {
                if (!existing.fingerprint().equals(fingerprint)) {
                    sendProblem(ex, 409, "https://errors.ldo11.dev/idempotency-conflict", "Idempotency Conflict",
                        "Idempotency-Key was already used with a different payment payload.", path);
                    return;
                }
                ex.getResponseHeaders().set("X-Idempotent-Replay", "true");
                sendRawJson(ex, existing.statusCode(), existing.body());
                return;
            }
        }

        // Call upstream risk service (WireMock in tests)
        int riskOutcome = checkUpstreamRisk(recipientId);
        if (riskOutcome == -2) {
            sendProblem(ex, 502, "https://errors.ldo11.dev/bad-gateway", "Upstream Contract Violation",
                "Risk service returned an invalid response payload.", path);
            return;
        }
        if (riskOutcome == -1) {
            sendProblem(ex, 503, "https://errors.ldo11.dev/upstream-unavailable", "Risk Service Unavailable",
                "Upstream risk check is temporarily unavailable.", path);
            return;
        }
        if (riskOutcome >= 80) {
            sendProblem(ex, 422, "https://errors.ldo11.dev/risk-rejected", "Payment Rejected by Risk Policy",
                "Risk score exceeds policy threshold.", path);
            return;
        }

        String id = "pay-" + seq.incrementAndGet();
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("id", id);
        record.put("tenantId", principal.tenantId());
        record.put("recipientId", recipientId);
        record.put("amount", amount.setScale(2, java.math.RoundingMode.HALF_UP));
        record.put("currency", currency);
        record.put("status", "SETTLED");
        record.put("createdAt", Instant.now().toString());
        payments.put(id, record);

        String json = MAPPER.writeValueAsString(record);
        if (scopedKey != null) {
            idempotencyStore.put(scopedKey, new IdempotencyEntry(fingerprint, 201, json));
        }
        ex.getResponseHeaders().set("X-Idempotent-Replay", "false");
        sendRawJson(ex, 201, json);
    }

    /**
     * Returns risk score 0..100, -1 on upstream unavailable/429/timeout, -2 on malformed contract.
     */
    private int checkUpstreamRisk(String recipientId) {
        if (riskBaseUrl == null || riskBaseUrl.isBlank()) {
            return 10;
        }
        try {
            String encoded = URLEncoder.encode(recipientId, StandardCharsets.UTF_8);
            HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(riskBaseUrl + "/risk/score?recipientId=" + encoded))
                .timeout(Duration.ofSeconds(1))
                .GET()
                .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() == 429 || resp.statusCode() >= 500) {
                return -1;
            }
            if (resp.statusCode() != 200) {
                return -2;
            }
            Map<String, Object> body = MAPPER.readValue(resp.body(), new TypeReference<>() {});
            Object scoreObj = body.get("riskScore");
            if (!(scoreObj instanceof Number num)) {
                return -2;
            }
            return num.intValue();
        } catch (HttpTimeoutException e) {
            return -1;
        } catch (JacksonException e) {
            return -2;
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            return -1;
        } catch (Exception e) {
            return -2;
        }
    }

    private byte[] readBodyLimited(InputStream in) throws IOException {
        byte[] buf = in.readNBytes(MAX_BODY_BYTES + 1);
        return buf.length > MAX_BODY_BYTES ? null : buf;
    }

    private Map<String, String> parseQuery(String rawQuery) {
        Map<String, String> out = new LinkedHashMap<>();
        if (rawQuery == null || rawQuery.isBlank()) return out;
        for (String pair : rawQuery.split("&")) {
            int idx = pair.indexOf('=');
            if (idx > 0) {
                String k = URLDecoder.decode(pair.substring(0, idx), StandardCharsets.UTF_8);
                String v = URLDecoder.decode(pair.substring(idx + 1), StandardCharsets.UTF_8);
                out.put(k, v);
            }
        }
        return out;
    }

    private void sendProblem(HttpExchange ex, int status, String type, String title, String detail, String instance) throws IOException {
        Map<String, Object> problem = new LinkedHashMap<>();
        problem.put("type", type);
        problem.put("title", title);
        problem.put("status", status);
        problem.put("detail", detail);
        problem.put("instance", instance);
        byte[] bytes = MAPPER.writeValueAsBytes(problem);
        ex.getResponseHeaders().set("Content-Type", "application/problem+json; charset=utf-8");
        ex.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    private void sendJson(HttpExchange ex, int status, Object payload) throws IOException {
        sendRawJson(ex, status, MAPPER.writeValueAsString(payload));
    }

    private void sendRawJson(HttpExchange ex, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    public static void main(String[] args) throws IOException {
        int port = Integer.parseInt(System.getProperty("port", System.getenv().getOrDefault("PORT", "8080")));
        String riskUrl = System.getProperty("riskUrl", System.getenv().getOrDefault("RISK_BASE_URL", ""));
        LedgerApiServer api = new LedgerApiServer(port, riskUrl);
        api.start();
        System.out.println("LedgerApiServer listening on " + api.getBaseUrl());
    }
}
