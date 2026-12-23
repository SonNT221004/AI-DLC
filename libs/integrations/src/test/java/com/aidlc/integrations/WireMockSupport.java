package com.aidlc.integrations;

import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;

import com.aidlc.integrations.http.HttpSupport;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;

/** Server WireMock giả lập API Atlassian / GitHub cho test client HTTP thật. */
public abstract class WireMockSupport {

    protected WireMockServer wm;
    protected HttpSupport http = new HttpSupport(IntegrationsProperties.defaults().http());

    @BeforeEach
    void startWireMock() {
        wm = new WireMockServer(options().dynamicPort().http2PlainDisabled(true));
        wm.start();
        WireMock.configureFor("localhost", wm.port());
    }

    @AfterEach
    void stopWireMock() {
        wm.stop();
    }

    protected String baseUrl() {
        return wm.baseUrl();
    }
}
