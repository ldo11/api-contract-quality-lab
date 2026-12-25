package com.ldo11.lab;

import io.restassured.http.ContentType;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static io.restassured.RestAssured.given;
import static io.restassured.module.jsv.JsonSchemaValidator.matchesJsonSchemaInClasspath;
import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.assertEquals;

class IdempotencyTest extends BaseLabTest {

    @Test
    void replayWithSameKeyAndPayloadReturnsOriginalPaymentWithoutDuplicate() {
        Map<String, Object> body = Map.of("recipientId", "rcp-idem-1", "amount", 99.99, "currency", "USD");

        String firstId = given()
            .header("Authorization", "Bearer " + LedgerApiServer.TOKEN_TENANT_A_WRITER)
            .header("Idempotency-Key", "idem-key-123")
            .contentType(ContentType.JSON)
            .body(body)
        .when()
            .post("/api/v1/payments")
        .then()
            .statusCode(201)
            .header("X-Idempotent-Replay", "false")
            .extract()
            .path("id");

        String replayId = given()
            .header("Authorization", "Bearer " + LedgerApiServer.TOKEN_TENANT_A_WRITER)
            .header("Idempotency-Key", "idem-key-123")
            .contentType(ContentType.JSON)
            .body(body)
        .when()
            .post("/api/v1/payments")
        .then()
            .statusCode(201)
            .header("X-Idempotent-Replay", "true")
            .extract()
            .path("id");

        assertEquals(firstId, replayId);

        int totalAfterReplay = given()
            .header("Authorization", "Bearer " + LedgerApiServer.TOKEN_TENANT_A_VIEWER)
        .when()
            .get("/api/v1/payments")
        .then()
            .statusCode(200)
            .extract()
            .path("total");

        assertEquals(6, totalAfterReplay); // 5 seeded tenant-a + 1 new payment
    }

    @Test
    void sameIdempotencyKeyWithConflictingPayloadReturns409() {
        given()
            .header("Authorization", "Bearer " + LedgerApiServer.TOKEN_TENANT_A_WRITER)
            .header("Idempotency-Key", "idem-conflict-1")
            .contentType(ContentType.JSON)
            .body(Map.of("recipientId", "rcp-1", "amount", 10.00, "currency", "USD"))
        .when()
            .post("/api/v1/payments")
        .then()
            .statusCode(201);

        given()
            .header("Authorization", "Bearer " + LedgerApiServer.TOKEN_TENANT_A_WRITER)
            .header("Idempotency-Key", "idem-conflict-1")
            .contentType(ContentType.JSON)
            .body(Map.of("recipientId", "rcp-1", "amount", 20.00, "currency", "USD"))
        .when()
            .post("/api/v1/payments")
        .then()
            .statusCode(409)
            .contentType("application/problem+json")
            .body(matchesJsonSchemaInClasspath("schemas/problem-details.schema.json"))
            .body("title", equalTo("Idempotency Conflict"));
    }
}
