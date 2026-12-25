package com.ldo11.lab;

import io.restassured.http.ContentType;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static io.restassured.RestAssured.given;
import static io.restassured.module.jsv.JsonSchemaValidator.matchesJsonSchemaInClasspath;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.not;

class SecurityAndNegativeTest extends BaseLabTest {

    @Test
    void missingBearerTokenReturns401WithSecurityHeaders() {
        given()
        .when()
            .get("/api/v1/payments")
        .then()
            .statusCode(401)
            .contentType("application/problem+json")
            .header("X-Content-Type-Options", "nosniff")
            .header("Cache-Control", "no-store")
            .body(matchesJsonSchemaInClasspath("schemas/problem-details.schema.json"));
    }

    @Test
    void viewerScopeCannotCreatePayments() {
        given()
            .header("Authorization", "Bearer " + LedgerApiServer.TOKEN_TENANT_A_VIEWER)
            .contentType(ContentType.JSON)
            .body(Map.of("recipientId", "rcp-1", "amount", 50.00, "currency", "USD"))
        .when()
            .post("/api/v1/payments")
        .then()
            .statusCode(403)
            .contentType("application/problem+json")
            .body("title", equalTo("Insufficient Scope"));
    }

    @Test
    void crossTenantReadIsBlockedPreventingBolaIdor() {
        given()
            .header("Authorization", "Bearer " + LedgerApiServer.TOKEN_TENANT_A_VIEWER)
        .when()
            .get("/api/v1/payments/pay-b001")
        .then()
            .statusCode(403)
            .contentType("application/problem+json")
            .body(matchesJsonSchemaInClasspath("schemas/problem-details.schema.json"));
    }

    @Test
    void negativeAmountAndUnsupportedCurrencyReturn400WithoutStackTrace() {
        given()
            .header("Authorization", "Bearer " + LedgerApiServer.TOKEN_TENANT_A_WRITER)
            .contentType(ContentType.JSON)
            .body(Map.of("recipientId", "rcp-bad", "amount", -10, "currency", "XYZ"))
        .when()
            .post("/api/v1/payments")
        .then()
            .statusCode(400)
            .contentType("application/problem+json")
            .body("detail", containsString("currency"))
            .body("detail", containsString("amount"))
            .body(not(containsString("java.lang")));
    }

    @Test
    void malformedJsonBodyReturns400ProblemDetails() {
        given()
            .header("Authorization", "Bearer " + LedgerApiServer.TOKEN_TENANT_A_WRITER)
            .contentType(ContentType.JSON)
            .body("{not-valid-json")
        .when()
            .post("/api/v1/payments")
        .then()
            .statusCode(400)
            .contentType("application/problem+json")
            .body("title", equalTo("Invalid JSON"));
    }

    @Test
    void tamperedBearerTokenReturns401ProblemDetails() {
        given()
            .header("Authorization", "Bearer tampered-or-expired-token-value")
        .when()
            .get("/api/v1/payments")
        .then()
            .statusCode(401)
            .contentType("application/problem+json")
            .body(matchesJsonSchemaInClasspath("schemas/problem-details.schema.json"))
            .body("title", equalTo("Unauthorized"));
    }

    @Test
    void oversizedPayloadExceeding16KbReturns413ProblemDetails() {
        String hugeNotes = "X".repeat(18 * 1024);
        given()
            .header("Authorization", "Bearer " + LedgerApiServer.TOKEN_TENANT_A_WRITER)
            .contentType(ContentType.JSON)
            .body(Map.of("recipientId", "rcp-large", "amount", 25.00, "currency", "USD", "padding", hugeNotes))
        .when()
            .post("/api/v1/payments")
        .then()
            .statusCode(413)
            .contentType("application/problem+json")
            .body(matchesJsonSchemaInClasspath("schemas/problem-details.schema.json"))
            .body("title", equalTo("Payload Too Large"));
    }
}
