package com.tririvenord.common;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Who a per-IP quota counts against.
 *
 * <p>By default the remote address, and only the remote address: any
 * forwarding header is written by the caller unless a trusted proxy is known
 * to overwrite it, and a limit keyed on a value the caller picks is not a
 * limit. Behind a proxy, though, the remote address is the proxy's, and every
 * caller in the world shares one quota. So a deployment names the single
 * header its own proxy overwrites, such as {@code CF-Connecting-IP} behind
 * Cloudflare. Not {@code X-Forwarded-For}: proxies append to it, so its first
 * entry is still the caller's to choose.
 */
@Component
public class ClientAddress {
    /** The longest textual IPv6 address. Anything longer is not an address. */
    private static final int MAX_LENGTH = 45;

    private final String trustedHeader;

    public ClientAddress(@Value("${app.client-ip-header:}") String trustedHeader) {
        this.trustedHeader = trustedHeader.trim();
    }

    public String of(HttpServletRequest request) {
        if (!trustedHeader.isEmpty()) {
            String value = request.getHeader(trustedHeader);
            if (value != null && !value.isBlank() && value.trim().length() <= MAX_LENGTH) {
                return value.trim();
            }
        }
        return request.getRemoteAddr();
    }
}
