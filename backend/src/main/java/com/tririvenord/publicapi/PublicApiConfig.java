package com.tririvenord.publicapi;

import com.tririvenord.common.ClientAddress;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.servers.Server;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.List;

/** The per-IP limit and the published description of {@code /api/v1}. */
@Configuration
public class PublicApiConfig implements WebMvcConfigurer {
    public static final String LIMIT_HEADER = "X-RateLimit-Limit";
    public static final String REMAINING_HEADER = "X-RateLimit-Remaining";

    private final PublicApiRateLimiter limiter;
    private final ClientAddress clientAddress;

    public PublicApiConfig(PublicApiRateLimiter limiter, ClientAddress clientAddress) {
        this.limiter = limiter;
        this.clientAddress = clientAddress;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                PublicApiRateLimiter.Decision decision = limiter.check(clientAddress.of(request));
                response.setHeader(LIMIT_HEADER, String.valueOf(decision.limit()));
                response.setHeader(REMAINING_HEADER, String.valueOf(decision.remaining()));
                if (!decision.allowed()) {
                    response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(decision.retryAfterSeconds()));
                    throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                            "Too many requests from this address. Try again in "
                                    + decision.retryAfterSeconds() + " seconds.");
                }
                return true;
            }
        }).addPathPatterns("/api/v1/**");
    }

    @Bean
    public OpenAPI publicApiDescription() {
        return new OpenAPI()
                .info(new Info()
                        .title("Tri Rive-Nord API")
                        .version("v1")
                        .description("""
                                Collection calendars and sorting guides for Blainville, Sainte-Thérèse, \
                                Boisbriand and Rosemère, Quebec. Free, no key. Text comes in French (fr), \
                                English (en) and Chinese (zh).

                                Each address has a per-minute limit, reported in X-RateLimit-Limit and \
                                X-RateLimit-Remaining. Over it, the answer is 429 with Retry-After. \
                                Questions also have an hourly limit.

                                This is not an official municipal service. Dates past a city's printed \
                                2026 calendar are projected, and their note says so: check with the city."""))
                // Relative on purpose. Behind a TLS proxy the application sees
                // plain http, and a generated http:// URL would have the
                // browser block every "Try it out" as mixed content.
                .servers(List.of(new Server().url("/")));
    }
}
