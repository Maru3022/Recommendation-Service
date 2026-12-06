package com.example.recommendationservice.config;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import static org.junit.jupiter.api.Assertions.assertEquals;

class GatewayTrustFilterTest {
    @Test void rejectsForgedIdentityFromDirectRequest() throws Exception {
        var request = new MockHttpServletRequest(); request.addHeader("X-User-Id", "victim");
        var response = new MockHttpServletResponse();
        new GatewayTrustFilter("gateway-secret").doFilter(request, response, new MockFilterChain());
        assertEquals(403, response.getStatus());
    }

    @Test void acceptsIdentityOnlyWithGatewaySecret() throws Exception {
        var request = new MockHttpServletRequest();
        request.addHeader("X-User-Id", "owner-1");
        request.addHeader("X-User-Role", "USER");
        request.addHeader("X-Internal-Gateway-Secret", "gateway-secret");
        var response = new MockHttpServletResponse();
        var chain = new MockFilterChain();

        new GatewayTrustFilter("gateway-secret").doFilter(request, response, chain);

        assertEquals(200, response.getStatus());
    }
}
