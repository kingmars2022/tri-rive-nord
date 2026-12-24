package com.tririvenord.assistant;

import com.tririvenord.common.LanguageCode;
import com.tririvenord.municipality.Municipality;

import java.util.Map;

/**
 * The town whose guide an answer comes from, as the answer names it.
 *
 * <p>Answers used to say "According to the Blainville sorting guide" whatever
 * town was asked about, because the wording predates the other three: a
 * Rosemere resident got Rosemere's bin under Blainville's name. The town now
 * travels with the question, so whatever words an answer, the name and the
 * website it points to are the town's own.
 *
 * @param name    the town's name as residents read it
 * @param website the bare host of the town's page ("ville.rosemere.qc.ca"),
 *                or null when no page is on file
 */
public record GuideCity(String name, String website) {
    /** Said when a town has no published source on file. */
    private static final Map<LanguageCode, String> NO_WEBSITE = Map.of(
            LanguageCode.fr, "le site de la Ville",
            LanguageCode.en, "the city's website",
            LanguageCode.zh, "市政府网站"
    );

    public static GuideCity of(Municipality municipality) {
        return new GuideCity(municipality.name(), hostOf(municipality.sourceUrl()));
    }

    /** Where to send a resident when the guide has no answer: the town's own site. */
    public String whereToLook(LanguageCode language) {
        return website == null ? NO_WEBSITE.get(language) : website;
    }

    /** The bare host, because a resident is being told where to look, not given a link. */
    static String hostOf(String url) {
        if (url == null || url.isBlank()) {
            return null;
        }
        try {
            String host = java.net.URI.create(url).getHost();
            return host == null ? url : host.replaceFirst("^www\\.", "");
        } catch (RuntimeException e) {
            return url;
        }
    }
}
