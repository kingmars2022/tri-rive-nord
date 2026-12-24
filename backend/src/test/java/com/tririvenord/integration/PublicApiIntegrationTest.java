package com.tririvenord.integration;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The public API as an outside caller meets it, through the real filter chain. */
@Tag("integration")
@SpringBootTest
@AutoConfigureMockMvc
class PublicApiIntegrationTest {
    private static final String BASE = "/api/v1/municipalities";
    private static final String STRANGER = "https://someone-elses-site.example";

    @DynamicPropertySource
    static void infrastructureProperties(DynamicPropertyRegistry registry) {
        IntegrationEnvironment.register(registry);
        registry.add("app.client-ip-header", () -> "CF-Connecting-IP");
        registry.add("app.public-api.requests-per-minute", () -> "20");
    }

    @Autowired
    private MockMvc mockMvc;

    /** Each test calls from its own address, so none uses up another's quota. */
    private static MockHttpServletRequestBuilder from(String ip, MockHttpServletRequestBuilder request) {
        return request.header("CF-Connecting-IP", ip);
    }

    @Test
    void servesEveryCityWithoutAKeyOrInternalIds() throws Exception {
        String ip = "203.0.113.1";
        mockMvc.perform(from(ip, get(BASE))).andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(4)));
        for (String slug : new String[]{"blainville", "sainte-therese", "boisbriand", "rosemere"}) {
            mockMvc.perform(from(ip, get(BASE + "/" + slug + "/sorting-items")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.length()", greaterThan(10)))
                    .andExpect(jsonPath("$[0].fr.name").isNotEmpty())
                    .andExpect(jsonPath("$[0].id").doesNotExist());
            mockMvc.perform(from(ip, get(BASE + "/" + slug + "/notices"))).andExpect(status().isOk());
        }
    }

    @Test
    void givesASectorItsOwnCollectionsAndTheCityWideOnes() throws Exception {
        mockMvc.perform(from("203.0.113.2", get(BASE + "/blainville/collections"))
                        .param("sector", "north").param("days", "30"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].sector", hasItem("north")))
                .andExpect(jsonPath("$[*].sector", hasItem("all")))
                .andExpect(jsonPath("$[*].sector", everyItem(not("south"))))
                .andExpect(jsonPath("$[0].date").isNotEmpty())
                .andExpect(jsonPath("$[0].note.fr").isNotEmpty())
                .andExpect(jsonPath("$[0].municipalityId").doesNotExist());
    }

    @Test
    void answersAQuestionFromTheCitysGuide() throws Exception {
        mockMvc.perform(from("203.0.113.3", post(BASE + "/blainville/questions"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"Where does a dirty pizza box go?\",\"language\":\"en\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.grounded").value(true))
                .andExpect(jsonPath("$.sources[0].binColor").value("brown"));
    }

    @Test
    void explainsBadRequestsInOneShape() throws Exception {
        String ip = "203.0.113.4";
        mockMvc.perform(from(ip, get(BASE + "/laval/notices")))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.message").isNotEmpty());
        mockMvc.perform(from(ip, get(BASE + "/blainville/collections")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Missing parameter: sector"));
        mockMvc.perform(from(ip, get(BASE + "/blainville/collections")).param("sector", "all").param("days", "x"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Invalid value for: days"));
        mockMvc.perform(from(ip, get(BASE + "/blainville/collections")).param("sector", "all").param("days", "99"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.fieldErrors.days").isNotEmpty());
        mockMvc.perform(from(ip, post(BASE + "/blainville/questions"))
                        .contentType(MediaType.APPLICATION_JSON).content("{"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").isNotEmpty());
    }

    @Test
    void limitsEachAddressAndLeavesTheSiteAlone() throws Exception {
        String ip = "203.0.113.5";
        mockMvc.perform(from(ip, get(BASE + "/blainville")))
                .andExpect(header().string("X-RateLimit-Limit", "20"));
        // Two windows' worth, so a minute turning over mid-test cannot hide the refusal.
        int refused = 0;
        for (int i = 0; i < 41; i++) {
            var response = mockMvc.perform(from(ip, get(BASE + "/blainville"))).andReturn().getResponse();
            if (response.getStatus() == 429) {
                refused++;
                org.junit.jupiter.api.Assertions.assertNotNull(response.getHeader("Retry-After"));
            }
        }
        org.junit.jupiter.api.Assertions.assertTrue(refused > 0, "never refused");
        mockMvc.perform(from("203.0.113.6", get(BASE + "/blainville"))).andExpect(status().isOk());
        mockMvc.perform(from(ip, get("/api/municipalities")))
                .andExpect(status().isOk()).andExpect(header().doesNotExist("X-RateLimit-Limit"));
    }

    @Test
    void letsAnyOriginCallItButOnlyIt() throws Exception {
        mockMvc.perform(options(BASE + "/blainville/questions").header("Origin", STRANGER)
                        .header("Access-Control-Request-Method", "POST")
                        .header("Access-Control-Request-Headers", "content-type"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "*"));
        mockMvc.perform(options("/api/admin/notices").header("Origin", STRANGER)
                        .header("Access-Control-Request-Method", "POST"))
                .andExpect(status().isForbidden());
    }

    @Test
    void documentsThePublicApiAndNothingElse() throws Exception {
        mockMvc.perform(from("203.0.113.7", get("/api/v1/openapi")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.info.title").value("Tri Rive-Nord API"))
                .andExpect(jsonPath("$.servers[0].url").value("/"))
                .andExpect(jsonPath("$.paths.length()").value(7))
                .andExpect(jsonPath("$.paths.keys()", everyItem(startsWith("/api/v1/"))));
        mockMvc.perform(get("/docs")).andExpect(status().is3xxRedirection());
        mockMvc.perform(get("/swagger-ui/index.html")).andExpect(status().isOk());
    }
}
