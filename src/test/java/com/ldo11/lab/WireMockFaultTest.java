package com.ldo11.lab;

import io.restassured.http.ContentType;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.restassured.RestAssured.given;
import static io.restassured.module.jsv.JsonSchemaValidator.matchesJsonSchemaInClasspath;
import static org.hamcrest.Matchers.equalTo;

class WireMockFaultTest extends BaseLabTest {

    @Test
    void highRiskScoreFromUpstreamRejectsPaymentWith422() {
        wireMock.stubFor(get(urlPathEqualTo("/risk/score"))
            .willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody("{\"riskScore\": 95}")));

        given()
            .header("Authorization", "Bearer " + LedgerApiServer.TOKEN_TENANT_A_WRITER)
            .contentType(ContentType.JSON)
            .body(Map.of("recipientId", "rcp-risky", "amount", 500.00, "currency", "USD"))
        .when()
            .post("/api/v1/payments")
        .then()
            .statusCode(422)
            .contentType("application/problem+json")
            .body(matchesJsonSchemaInClasspath("schemas/problem-details.schema.json"))
            .body("title", equalTo("Payment Rejected by Risk Policy"));
    }

    @Test
    void upstream503MapsToCleanRfc7807ServiceUnavailable() {
        wireMock.stubFor(get(urlPathEqualTo("/risk/score"))
            .willReturn(aResponse().withStatus(503)));

        given()
            .header("Authorization", "Bearer " + LedgerApiServer.TOKEN_TENANT_A_WRITER)
            .contentType(ContentType.JSON)
            .body(Map.of("recipientId", "rcp-503", "amount", 100.00, "currency", "USD"))
        .when()
            .post("/api/v1/payments")
        .then()
            .statusCode(503)
            .contentType("application/problem+json")
            .body(matchesJsonSchemaInClasspath("schemas/problem-details.schema.json"));
    }

    @Test
    void upstream429MapsTo503WithoutLeakingInternalError() {
        wireMock.stubFor(get(urlPathEqualTo("/risk/score"))
            .willReturn(aResponse().withStatus(429)));

        given()
            .header("Authorization", "Bearer " + LedgerApiServer.TOKEN_TENANT_A_WRITER)
            .contentType(ContentType.JSON)
            .body(Map.of("recipientId", "rcp-429", "amount", 100.00, "currency", "USD"))
        .when()
            .post("/api/v1/payments")
        .then()
            .statusCode(503)
            .contentType("application/problem+json");
    }

    @Test
    void malformedUpstreamPayloadMapsTo502BadGateway() {
        wireMock.stubFor(get(urlPathEqualTo("/risk/score"))
            .willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody("{\"unexpected\": \"contract-break\"}")));

        given()
            .header("Authorization", "Bearer " + LedgerApiServer.TOKEN_TENANT_A_WRITER)
            .contentType(ContentType.JSON)
            .body(Map.of("recipientId", "rcp-bad-contract", "amount", 100.00, "currency", "USD"))
        .when()
            .post("/api/v1/payments")
        .then()
            .statusCode(502)
            .contentType("application/problem+json")
            .body(matchesJsonSchemaInClasspath("schemas/problem-details.schema.json"));
    }

    @Test
    void upstreamTimeoutMapsTo503() {
        wireMock.stubFor(get(urlPathEqualTo("/risk/score"))
            .willReturn(aResponse().withStatus(200)
                .withFixedDelay(1500)
                .withHeader("Content-Type", "application/json")
                .withBody("{\"riskScore\": 10}")));

        given()
            .header("Authorization", "Bearer " + LedgerApiServer.TOKEN_TENANT_A_WRITER)
            .contentType(ContentType.JSON)
            .body(Map.of("recipientId", "rcp-slow", "amount", 100.00, "currency", "USD"))
        .when()
            .post("/api/v1/payments")
        .then()
            .statusCode(503)
            .contentType("application/problem+json");
    }

    @Test
    void nonJsonHtmlUpstreamResponseMapsTo502BadGateway() {
        wireMock.stubFor(get(urlPathEqualTo("/risk/score"))
            .willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "text/html")
                .withBody("<html><body>Upstream proxy HTML page</body></html>")));

        given()
            .header("Authorization", "Bearer " + LedgerApiServer.TOKEN_TENANT_A_WRITER)
            .contentType(ContentType.JSON)
            .body(Map.of("recipientId", "rcp-html-fault", "amount", 100.00, "currency", "USD"))
        .when()
            .post("/api/v1/payments")
        .then()
            .statusCode(502)
            .contentType("application/problem+json")
            .body(matchesJsonSchemaInClasspath("schemas/problem-details.schema.json"))
            .body("title", equalTo("Upstream Contract Violation"));
    }
}
