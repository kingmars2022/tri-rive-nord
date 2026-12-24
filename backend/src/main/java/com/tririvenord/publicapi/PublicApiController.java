package com.tririvenord.publicapi;

import com.tririvenord.assistant.AssistantRateLimiter;
import com.tririvenord.assistant.AssistantService;
import com.tririvenord.assistant.dto.AssistantRequest;
import com.tririvenord.collection.CollectionService;
import com.tririvenord.common.ClientAddress;
import com.tririvenord.common.Sector;
import com.tririvenord.municipality.MunicipalityController;
import com.tririvenord.municipality.MunicipalityService;
import com.tririvenord.municipality.dto.MunicipalityView;
import com.tririvenord.notice.SpecialNoticeService;
import com.tririvenord.publicapi.PublicApiModels.Answer;
import com.tririvenord.publicapi.PublicApiModels.Collection;
import com.tririvenord.publicapi.PublicApiModels.GuideEntry;
import com.tririvenord.publicapi.PublicApiModels.Notice;
import com.tririvenord.publicapi.PublicApiModels.Question;
import com.tririvenord.sorting.SortingItemService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.MediaType;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * The public API: what residents can read on the site, for other programs.
 *
 * <p>No key and no account. It reuses the site's services and adds no rules
 * of its own, so the two cannot disagree about a date or a bin.
 */
@Validated
@RestController
@RequestMapping(path = "/api/v1/municipalities", produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "Municipalities", description = "Calendars, sorting guides and notices, one city at a time")
public class PublicApiController {
    private final MunicipalityController municipalityViews;
    private final MunicipalityService municipalities;
    private final CollectionService collections;
    private final SortingItemService sortingItems;
    private final SpecialNoticeService notices;
    private final AssistantService assistant;
    private final AssistantRateLimiter assistantQuota;
    private final ClientAddress clientAddress;

    public PublicApiController(MunicipalityController municipalityViews, MunicipalityService municipalities,
                               CollectionService collections, SortingItemService sortingItems,
                               SpecialNoticeService notices, AssistantService assistant,
                               AssistantRateLimiter assistantQuota, ClientAddress clientAddress) {
        this.municipalityViews = municipalityViews;
        this.municipalities = municipalities;
        this.collections = collections;
        this.sortingItems = sortingItems;
        this.notices = notices;
        this.assistant = assistant;
        this.assistantQuota = assistantQuota;
        this.clientAddress = clientAddress;
    }

    @GetMapping
    @Operation(summary = "List the cities, with their sectors")
    public List<MunicipalityView> list() {
        return municipalityViews.list();
    }

    @GetMapping("/{slug}")
    @Operation(summary = "One city")
    public MunicipalityView one(@Parameter(example = "blainville") @PathVariable String slug) {
        return municipalityViews.one(slug);
    }

    @GetMapping("/{slug}/streets")
    @Operation(summary = "Find a street's sector",
            description = "Only for cities where hasStreetDirectory is true. Type at least two letters.")
    public List<MunicipalityView.StreetView> streets(
            @Parameter(example = "boisbriand") @PathVariable String slug, @RequestParam String q) {
        return municipalityViews.streets(slug, q);
    }

    @GetMapping("/{slug}/collections")
    @Operation(summary = "Upcoming collections for a sector",
            description = "From today, Quebec time. City-wide collections are included for every sector.")
    public List<Collection> collections(
            @Parameter(example = "blainville") @PathVariable String slug,
            @Parameter(description = "A sector code from the city's list", example = "north",
                    schema = @Schema(type = "string")) @RequestParam Sector sector,
            @Parameter(description = "How many days ahead") @RequestParam(defaultValue = "14")
            @Min(1) @Max(62) int days) {
        var city = municipalities.requireBySlug(slug);
        municipalities.requireSector(city, sector);
        return collections.upcoming(city.id(), sector, days).stream().map(Collection::from).toList();
    }

    @GetMapping("/{slug}/sorting-items")
    @Operation(summary = "The city's whole sorting guide")
    public List<GuideEntry> sortingItems(@Parameter(example = "blainville") @PathVariable String slug) {
        return sortingItems.guide(municipalities.requireBySlug(slug).id()).stream().map(GuideEntry::from).toList();
    }

    @GetMapping("/{slug}/notices")
    @Operation(summary = "Notices in effect today")
    public List<Notice> notices(@Parameter(example = "blainville") @PathVariable String slug) {
        return notices.active(municipalities.requireBySlug(slug).id()).stream().map(Notice::from).toList();
    }

    @PostMapping("/{slug}/questions")
    @Operation(summary = "Ask where an item goes",
            description = "Answered only from the city's guide; grounded is false when the guide does not cover it.")
    public Answer ask(@Parameter(example = "blainville") @PathVariable String slug,
                      @Valid @RequestBody Question question, HttpServletRequest http) {
        municipalities.requireBySlug(slug);
        // The same quota as the site's own assistant, so this is not a way
        // around the limit that protects a paid model.
        assistantQuota.check(clientAddress.of(http));
        return Answer.from(assistant.ask(
                new AssistantRequest(question.question(), question.language(), slug)));
    }
}
