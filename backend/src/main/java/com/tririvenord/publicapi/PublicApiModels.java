package com.tririvenord.publicapi;

import com.tririvenord.collection.BinColor;
import com.tririvenord.collection.CollectionEvent;
import com.tririvenord.collection.CollectionType;
import com.tririvenord.common.LanguageCode;
import com.tririvenord.notice.SpecialNotice;
import com.tririvenord.sorting.DestinationType;
import com.tririvenord.sorting.dto.SortingItemResponse;
import com.tririvenord.sorting.dto.TranslationView;
import com.tririvenord.assistant.dto.AssistantAnswer;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.util.List;

/**
 * What {@code /api/v1} promises to outside callers.
 *
 * <p>Separate from the shapes the website uses, so a page can change what it
 * needs without breaking someone else's program. Database ids are left out:
 * the calendar is rebuilt from its rules, so they do not stay put.
 */
public final class PublicApiModels {
    private PublicApiModels() {
    }

    public record Text(String fr, String en, String zh) {
    }

    public record Collection(LocalDate date, String sector, CollectionType type, BinColor binColor,
                             Text note, String sourceUrl) {
        static Collection from(CollectionEvent event) {
            return new Collection(event.collectionDate(), event.sector().code(), event.collectionType(),
                    event.binColor(), new Text(event.noteFr(), event.noteEn(), event.noteZh()), event.sourceUrl());
        }
    }

    public record Notice(LocalDate startsOn, LocalDate endsOn, Text title, Text body, String sourceUrl) {
        static Notice from(SpecialNotice notice) {
            return new Notice(notice.startsOn(), notice.endsOn(),
                    new Text(notice.titleFr(), notice.titleEn(), notice.titleZh()),
                    new Text(notice.bodyFr(), notice.bodyEn(), notice.bodyZh()), notice.sourceUrl());
        }
    }

    public record GuideEntry(DestinationType destinationType, BinColor binColor,
                             TranslationView fr, TranslationView en, TranslationView zh, String sourceUrl) {
        static GuideEntry from(SortingItemResponse item) {
            return new GuideEntry(item.destinationType(), item.binColor(),
                    item.fr(), item.en(), item.zh(), item.sourceUrl());
        }
    }

    public record Question(@NotBlank @Size(max = 300) String question, @NotNull LanguageCode language) {
    }

    /** @param grounded false when the guide does not cover the question; the answer then says so */
    public record Answer(String answer, boolean grounded, List<Source> sources) {
        static Answer from(AssistantAnswer answer) {
            return new Answer(answer.answer(), answer.grounded(), answer.sources().stream()
                    .map(s -> new Source(s.name(), s.destinationType(), s.binColor(), s.sourceUrl()))
                    .toList());
        }
    }

    public record Source(String name, String destinationType, String binColor, String sourceUrl) {
    }
}
