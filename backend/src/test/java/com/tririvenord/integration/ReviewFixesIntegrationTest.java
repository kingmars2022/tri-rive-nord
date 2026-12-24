package com.tririvenord.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tririvenord.collection.CollectionCalendarTopUp;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** What the December 2026 review reproduced by hand, kept from coming back. */
@Tag("integration")
@SpringBootTest
@AutoConfigureMockMvc
class ReviewFixesIntegrationTest {
    private static final String MARKER = "test://review-fixes";
    private static final String RESIDENT = "review-fixes@test.local";

    @DynamicPropertySource
    static void infrastructureProperties(DynamicPropertyRegistry registry) {
        IntegrationEnvironment.register(registry);
    }

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private CollectionCalendarTopUp topUp;

    @BeforeEach
    @AfterEach
    void restore() {
        jdbc.update("delete from outbox_event where aggregate_id in (select id from special_notice where source_url = ?)", MARKER);
        jdbc.update("delete from resident_notification where notice_id in (select id from special_notice where source_url = ?)", MARKER);
        jdbc.update("delete from special_notice where source_url = ?", MARKER);
        jdbc.update("delete from user_preference where user_id = (select id from app_user where email = ?)", RESIDENT);
        jdbc.update("delete from app_user where email = ?", RESIDENT);
        jdbc.update("delete from collection_holiday where source_url = ?", MARKER);
        jdbc.update("delete from collection_event where source_url = ?", MARKER);
        jdbc.update("delete from collection_event where auto_generated = true and collection_date >= current_date");
        jdbc.update("update collection_schedule_rule set generated_through = current_date - 1 "
                + "where generated_through > current_date - 1");
        topUp.topUp();
    }

    private String token(String path, String email, String password) throws Exception {
        String body = mockMvc.perform(post(path).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("email", email, "password", password))))
                .andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("token").asText();
    }

    private ResultActions asAdmin(MockHttpServletRequestBuilder request, Map<String, Object> body) throws Exception {
        return mockMvc.perform(request.param("municipality", "blainville")
                .header("Authorization", "Bearer " + token("/api/auth/login",
                        IntegrationEnvironment.ADMIN_EMAIL, IntegrationEnvironment.ADMIN_PASSWORD))
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)));
    }

    private Map<String, Object> notice(String title, int startsIn, int endsIn, boolean active) {
        Map<String, Object> body = new HashMap<>();
        body.put("startsOn", LocalDate.now().plusDays(startsIn).toString());
        body.put("endsOn", LocalDate.now().plusDays(endsIn).toString());
        for (String language : List.of("Fr", "En", "Zh")) {
            body.put("title" + language, title);
            body.put("body" + language, "text");
        }
        body.put("sourceUrl", MARKER);
        body.put("active", active);
        return body;
    }

    private Map<String, Object> organics(LocalDate date, String note) {
        return new HashMap<>(Map.of("collectionDate", date.toString(), "sector", "all", "collectionType", "organic",
                "binColor", "brown", "noteFr", note, "noteEn", note, "noteZh", note, "sourceUrl", MARKER));
    }

    private Map<String, Object> holiday(LocalDate date) {
        return Map.of("holidayDate", date.toString(), "nameFr", "Test", "nameEn", "Test", "nameZh", "Test",
                "shiftDays", 1, "sector", "all", "sourceUrl", MARKER, "active", true);
    }

    private List<LocalDate> organicsDates(LocalDate from, LocalDate to) {
        return jdbc.queryForList("select collection_date from collection_event where municipality_id = 1 "
                + "and collection_type = 'organic' and collection_date between ? and ? order by 1", LocalDate.class, from, to);
    }

    private long idOn(LocalDate date) {
        return jdbc.queryForObject("select id from collection_event where municipality_id = 1 "
                + "and collection_type = 'organic' and collection_date = ?", Long.class, date);
    }

    /** A Thursday the calendar already holds, with room before it. */
    private LocalDate anOrganicsDay() {
        return jdbc.queryForObject("select min(collection_date) from collection_event where municipality_id = 1 "
                + "and collection_type = 'organic' and collection_date > current_date + 30", LocalDate.class);
    }

    @Test
    void theInboxShowsOnlyNoticesThatAreCurrentAndPublished() throws Exception {
        String resident = token("/api/auth/register", RESIDENT, "Resident123!");
        asAdmin(post("/api/admin/notices"), notice("expired", -9, -2, true)).andExpect(status().isCreated());
        asAdmin(post("/api/admin/notices"), notice("future", 5, 9, true)).andExpect(status().isCreated());
        asAdmin(post("/api/admin/notices"), notice("current", -1, 1, true)).andExpect(status().isCreated());
        String draft = asAdmin(post("/api/admin/notices"), notice("draft", -1, 1, false))
                .andReturn().getResponse().getContentAsString();

        mockMvc.perform(get("/api/notifications").header("Authorization", "Bearer " + resident))
                .andExpect(jsonPath("$[*].titleFr").value(org.hamcrest.Matchers.contains("current")));
        mockMvc.perform(get("/api/notifications/unread-count").header("Authorization", "Bearer " + resident))
                .andExpect(jsonPath("$.unread").value(1));

        // A draft appears once it is published.
        asAdmin(put("/api/admin/notices/" + json.readTree(draft).get("id").asLong()), notice("draft", -1, 1, true))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/notifications/unread-count").header("Authorization", "Bearer " + resident))
                .andExpect(jsonPath("$.unread").value(2));
    }

    /** It used to go back to its old day, note and all; keeping both days would be as wrong. */
    @Test
    void aCollectionMovedByHandSurvivesAHolidayRebuildAndIsNotDoubled() throws Exception {
        LocalDate day = anOrganicsDay();
        LocalDate movedTo = day.plusDays(1);
        asAdmin(put("/api/admin/collections/" + idOn(day)), organics(movedTo, "storm")).andExpect(status().isOk());

        // A closure earlier on, then one on the very day it was due.
        for (LocalDate closed : List.of(day.minusDays(14), day)) {
            String created = asAdmin(post("/api/admin/collection-holidays"), holiday(closed))
                    .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
            assertThat(organicsDates(day.minusDays(3), day.plusDays(3))).containsExactly(movedTo);
            asAdmin(delete("/api/admin/collection-holidays/" + json.readTree(created).get("id").asLong()), Map.of())
                    .andExpect(status().isNoContent());
            assertThat(organicsDates(day.minusDays(3), day.plusDays(3))).containsExactly(movedTo);
        }
        assertThat(jdbc.queryForObject("select note_en from collection_event where id = ?", String.class, idOn(movedTo)))
                .isEqualTo("storm");
        // The other weeks are untouched.
        assertThat(organicsDates(day.minusDays(7), day.plusDays(7)))
                .containsExactly(day.minusDays(7), movedTo, day.plusDays(7));
    }

    @Test
    void aClashOrAnOverlongTitleIsExplainedRatherThanA500() throws Exception {
        LocalDate day = anOrganicsDay();
        asAdmin(put("/api/admin/collections/" + idOn(day)), organics(day.plusDays(7), "x"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.message").isNotEmpty());
        asAdmin(post("/api/admin/collection-holidays"), holiday(day)).andExpect(status().isCreated());
        asAdmin(post("/api/admin/collection-holidays"), holiday(day)).andExpect(status().isConflict());
        asAdmin(post("/api/admin/notices"), notice("x".repeat(256), 0, 1, true))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.fieldErrors.titleFr").isNotEmpty());
    }

    @Test
    void every2027DateSaysItIsNotFromAPrintedCalendar_andTheFrenchIsAccented() {
        assertThat(jdbc.queryForList("select note_fr from collection_schedule_rule "
                + "where valid_until is null or valid_until > date '2027-01-01'", String.class))
                .isNotEmpty()
                .allSatisfy(note -> assertThat(note).containsAnyOf("en attendant celui de 2027", "prolongées au même rythme"));
        assertThat(jdbc.queryForList("select note_fr from collection_schedule_rule union "
                + "select note_fr from collection_event where note_fr is not null union select name_fr from collection_holiday", String.class))
                .allSatisfy(text -> assertThat(text).doesNotContainPattern(
                        "Dechets|dechets|[Mm]atieres|menageres|recuperables|verifiez|journee|Prolonge |D'apres|decembre|Noel| meme | a (mars|avril|novembre)"));
    }

    @Test
    void everyGeneratedCollectionKnowsItsOccurrence() {
        assertThat(jdbc.queryForObject("select count(*) from collection_event where auto_generated "
                + "and collection_date >= current_date and (rule_id is null or scheduled_date is null)", Integer.class)).isZero();
    }
}
