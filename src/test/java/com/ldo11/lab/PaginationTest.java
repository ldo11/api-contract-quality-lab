package com.ldo11.lab;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.junit.jupiter.api.Assertions.assertEquals;

class PaginationTest extends BaseLabTest {

    @Test
    void cursorPaginationReturnsStableNonOverlappingSet() {
        List<String> collected = new ArrayList<>();
        String cursor = null;
        do {
            var req = given()
                .header("Authorization", "Bearer " + LedgerApiServer.TOKEN_TENANT_A_VIEWER)
                .queryParam("limit", 2);
            if (cursor != null) req.queryParam("cursor", cursor);
            var resp = req.when().get("/api/v1/payments").then().statusCode(200).extract();
            List<String> ids = resp.path("items.id");
            collected.addAll(ids);
            cursor = resp.path("nextCursor");
        } while (cursor != null);

        assertEquals(5, collected.size());
        assertEquals(5, new HashSet<>(collected).size()); // zero duplicates
        assertEquals(List.of("pay-0001", "pay-0002", "pay-0003", "pay-0004", "pay-0005"), collected);
    }

    @Test
    void outOfRangeLimitValuesReturn400() {
        given()
            .header("Authorization", "Bearer " + LedgerApiServer.TOKEN_TENANT_A_VIEWER)
            .queryParam("limit", 0)
        .when()
            .get("/api/v1/payments")
        .then()
            .statusCode(400)
            .contentType("application/problem+json");

        given()
            .header("Authorization", "Bearer " + LedgerApiServer.TOKEN_TENANT_A_VIEWER)
            .queryParam("limit", 51)
        .when()
            .get("/api/v1/payments")
        .then()
            .statusCode(400)
            .contentType("application/problem+json");
    }

    @Test
    void unknownCursorReturnsEmptyPage() {
        given()
            .header("Authorization", "Bearer " + LedgerApiServer.TOKEN_TENANT_A_VIEWER)
            .queryParam("cursor", "pay-nonexistent")
        .when()
            .get("/api/v1/payments")
        .then()
            .statusCode(200)
            .body("items.size()", equalTo(0));
    }

    @Test
    void urlEncodedCursorParameterIsDecodedProperly() {
        given()
            .urlEncodingEnabled(false)
            .header("Authorization", "Bearer " + LedgerApiServer.TOKEN_TENANT_A_VIEWER)
        .when()
            .get("/api/v1/payments?cursor=pay%2D0002&limit=2")
        .then()
            .statusCode(200)
            .body("items[0].id", equalTo("pay-0003"));
    }
}
