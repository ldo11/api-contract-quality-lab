package com.ldo11.lab;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import io.restassured.RestAssured;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;

import java.io.IOException;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;

abstract class BaseLabTest {

    protected static WireMockServer wireMock;
    protected static LedgerApiServer apiServer;

    @BeforeAll
    static void startServers() throws IOException {
        wireMock = new WireMockServer(WireMockConfiguration.wireMockConfig().dynamicPort());
        wireMock.start();

        apiServer = new LedgerApiServer(0, wireMock.baseUrl());
        apiServer.start();

        RestAssured.baseURI = apiServer.getBaseUrl();
        RestAssured.enableLoggingOfRequestAndResponseIfValidationFails();
    }

    @BeforeEach
    void resetFixtures() {
        wireMock.resetAll();
        wireMock.stubFor(get(urlPathEqualTo("/risk/score"))
            .willReturn(aResponse()
                .withStatus(200)
                .withHeader("Content-Type", "application/json")
                .withBody("{\"riskScore\": 15}")));
        apiServer.resetState();
    }

    @AfterAll
    static void stopServers() {
        if (apiServer != null) apiServer.stop();
        if (wireMock != null) wireMock.stop();
    }
}
