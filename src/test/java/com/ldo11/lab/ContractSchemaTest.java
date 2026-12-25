package com.ldo11.lab;

import io.restassured.http.ContentType;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static io.restassured.RestAssured.given;
import static io.restassured.module.jsv.JsonSchemaValidator.matchesJsonSchemaInClasspath;
import static org.hamcrest.Matchers.equalTo;

class ContractSchemaTest extends BaseLabTest {

    @Test
    void createPaymentMatchesJsonSchema() {
        given()
            .header("Authorization", "Bearer " + LedgerApiServer.TOKEN_TENANT_A_WRITER)
            .contentType(ContentType.JSON)
            .body(Map.of("recipientId", "rcp-schema-1", "amount", 125.50, "currency", "USD"))
        .when()
            .post("/api/v1/payments")
        .then()
            .statusCode(201)
            .contentType(ContentType.JSON)
            .body(matchesJsonSchemaInClasspath("schemas/payment.schema.json"))
            .body("status", equalTo("SETTLED"));
    }

    @Test
    void listPaymentsMatchesPageSchema() {
        given()
            .header("Authorization", "Bearer " + LedgerApiServer.TOKEN_TENANT_A_VIEWER)
            .queryParam("limit", 2)
        .when()
            .get("/api/v1/payments")
        .then()
            .statusCode(200)
            .contentType(ContentType.JSON)
            .body(matchesJsonSchemaInClasspath("schemas/payments-page.schema.json"));
    }

    @Test
    void errorResponseStrictlyFollowsRfc7807ProblemDetailsSchema() {
        given()
            .header("Authorization", "Bearer " + LedgerApiServer.TOKEN_TENANT_A_VIEWER)
        .when()
            .get("/api/v1/payments/pay-does-not-exist")
        .then()
            .statusCode(404)
            .contentType("application/problem+json")
            .body(matchesJsonSchemaInClasspath("schemas/problem-details.schema.json"))
            .body("status", equalTo(404));
    }
}
