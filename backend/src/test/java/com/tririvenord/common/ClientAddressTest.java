package com.tririvenord.common;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ClientAddressTest {
    private static MockHttpServletRequest request(String header, String value) {
        var request = new MockHttpServletRequest();
        request.setRemoteAddr("10.0.0.1");
        if (value != null) {
            request.addHeader(header, value);
        }
        return request;
    }

    @Test
    void ignoresForwardingHeadersUnlessOneIsTrusted() {
        assertEquals("10.0.0.1", new ClientAddress("").of(request("CF-Connecting-IP", "203.0.113.9")));
        assertEquals("10.0.0.1", new ClientAddress("CF-Connecting-IP").of(request("X-Forwarded-For", "203.0.113.9")));
    }

    @Test
    void usesTheTrustedHeaderAndFallsBackWithoutIt() {
        var address = new ClientAddress("CF-Connecting-IP");
        assertEquals("203.0.113.9", address.of(request("CF-Connecting-IP", "203.0.113.9")));
        assertEquals("10.0.0.1", address.of(request("CF-Connecting-IP", null)));
        assertEquals("10.0.0.1", address.of(request("CF-Connecting-IP", "x".repeat(500))));
    }
}
