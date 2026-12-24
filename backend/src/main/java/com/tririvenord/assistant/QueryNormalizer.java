package com.tririvenord.assistant;

import com.tririvenord.common.LanguageCode;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * Strips function words out of a question before it reaches the full-text index.
 *
 * <p><b>Why the application does this and not MySQL.</b> InnoDB ships a
 * stopword list, and it is English-only. That gap is not theoretical: the
 * question "Quel est le numéro de téléphone du maire ?" — which the sorting
 * guide obviously cannot answer — matched the household-waste entry with a
 * score of 2.73, entirely on the word <i>est</i>, because "est" appears in that
 * entry's instruction and MySQL does not know it is a French copula. The
 * assistant answered a question about the mayor's phone number with bin
 * advice.
 *
 * <p>MySQL can be pointed at a custom stopword table, but that is a server
 * variable read at index-creation time — it would make correct behaviour
 * depend on how someone configured their MySQL, and quietly regress on a
 * machine where they hadn't. A list in the application travels with the code,
 * is unit-testable, and is visible to the next person reading it.
 *
 * <p>The search now runs in the application (SortingSearchIndex) and keeps
 * InnoDB's English-only list for parity, so this class still carries the
 * French half.
 *
 * <p>Chinese is left alone: it is searched by character pairs, which do not
 * depend on whitespace, so there are no word boundaries here to
 * strip on. Its false positives, if any, would need a different remedy.
 *
 * <p>The lists below are deliberately conservative — only words that cannot
 * carry meaning in a "where does this go?" question. Over-stripping would cost
 * recall, which is the more expensive mistake: a missed answer is invisible,
 * while a wrong one is not.
 */
final class QueryNormalizer {
    private static final Pattern NOT_WORD = Pattern.compile("[^\\p{L}\\p{N}]+");
    private static final Pattern DIACRITIC = Pattern.compile("\\p{M}+");

    // Short articles and prepositions are below the search's minimum word length, so
    // they could never match anyway - they are listed so that "is anything
    // meaningful left?" is a question this class can actually answer.
    private static final Set<String> FRENCH_SHORT = Set.of(
            "le", "la", "un", "de", "du", "au", "et", "en", "ce", "se", "je", "tu",
            "il", "on", "ma", "sa", "me", "te", "ne", "ni", "si", "va", "ai", "as",
            "a", "y", "l", "d", "c", "j", "n", "s", "t", "m");

    private static final Set<String> ENGLISH_SHORT = Set.of(
            "a", "an", "of", "to", "in", "on", "at", "it", "do", "be", "by", "or",
            "as", "if", "me", "i", "we", "he", "she", "my", "so", "up", "go");

    private static final Set<String> FRENCH = Set.of(
            "est", "sont", "etre", "une", "des", "les", "aux", "que", "qui", "quoi",
            "quel", "quelle", "quels", "quelles", "comment", "pour", "avec", "dans",
            "sur", "mon", "mes", "son", "ses", "leur", "leurs", "cette", "cet", "ces",
            "par", "pas", "plus", "mais", "donc", "ou", "dois", "puis", "peut", "peux",
            "vous", "nous", "elle", "ils", "elles", "cela", "chez", "vers", "sous",
            "entre", "alors", "tout", "tous", "toute", "toutes", "quand", "aussi",
            // Verb forms carrying no sorting meaning. "vont" earned its place
            // here: "Où vont les branches coupées ?" ranked the green-waste
            // entry above the dedicated Branches entry, because "vont" appears
            // in the green-waste instruction and tipped a near-tie.
            "vont", "vais", "aller", "faire", "fait", "faut", "doit", "doivent",
            "peuvent", "veux", "veut");

    private static final Set<String> ENGLISH = Set.of(
            "the", "is", "are", "was", "were", "does", "did", "what", "where", "when",
            "how", "why", "which", "who", "can", "could", "should", "would", "will",
            "shall", "this", "that", "these", "those", "and", "but", "for", "with",
            "from", "into", "about", "you", "your", "our", "their", "there", "here",
            "some", "any", "have", "has", "had", "been", "they", "them", "then");

    /**
     * "Can" is a container as often as it is a verb, and this is a guide to
     * containers. Stripping it always turned "soup can" into "soup", which no
     * guide lists; keeping it always would make "Can I recycle a chip bag?" a
     * question about cans. {@link #isContainer} tells the two apart from the
     * words around it.
     */
    private static final String CAN = "can";

    /** After "can", these begin the verb's subject: "can I", "can the lids". */
    private static final Set<String> SUBJECT_STARTS = Set.of(
            "i", "you", "we", "they", "he", "she", "it", "my", "your", "our", "their",
            "the", "a", "an", "this", "that", "these", "those", "some", "any");

    /** Before "can", these make it the thing: "a can", "the can", "my can". */
    private static final Set<String> DETERMINERS = Set.of(
            "a", "an", "the", "my", "your", "our", "their", "this", "that", "some", "any");

    private static final Set<String> PRONOUNS = Set.of("i", "you", "we", "they", "he", "she", "it");

    /** A question that already has one of these does not need "can" as its verb. */
    private static final Set<String> AUXILIARIES = Set.of(
            "do", "does", "did", "should", "would", "will", "could", "shall", "is", "are", "was", "were");

    /** Verbs "can" leads to: "which bin can batteries go in". */
    private static final Set<String> BARE_VERBS = Set.of("go", "be", "have");

    private QueryNormalizer() {
    }

    /**
     * @return the question with function words removed, or an empty string if
     *         nothing meaningful is left — which the retriever treats as "no
     *         results", i.e. a refusal
     */
    static String normalize(String question, LanguageCode language) {
        Set<String> stopwords = switch (language) {
            case fr -> union(FRENCH, FRENCH_SHORT);
            case en -> union(ENGLISH, ENGLISH_SHORT);
            case zh -> Set.of();
        };

        if (stopwords.isEmpty()) {
            return question.trim();
        }

        List<String> tokens = Arrays.stream(NOT_WORD.split(question.trim()))
                .filter(token -> !token.isEmpty())
                .toList();
        List<String> folded = tokens.stream().map(QueryNormalizer::fold).toList();
        return IntStream.range(0, tokens.size())
                .filter(i -> !stopwords.contains(folded.get(i))
                        || (language == LanguageCode.en && isContainer(folded, i)))
                .mapToObj(tokens::get)
                .collect(Collectors.joining(" "));
    }

    /** Whether the word at {@code i} is "can" the container rather than "can" the verb. */
    private static boolean isContainer(List<String> words, int i) {
        if (!CAN.equals(words.get(i))) {
            return false;
        }
        String before = i == 0 ? null : words.get(i - 1);
        String after = i == words.size() - 1 ? null : words.get(i + 1);

        if (after == null) {
            return before == null || !PRONOUNS.contains(before);
        }
        if (after.equals("of")) {
            return true;
        }
        if (SUBJECT_STARTS.contains(after)) {
            return false;
        }
        if (before == null) {
            return false;
        }
        if (DETERMINERS.contains(before)) {
            return true;
        }
        if (ENGLISH.contains(before) || ENGLISH_SHORT.contains(before)) {
            return false;
        }
        // Between two ordinary words. It is the verb if the question has a verb
        // for it to lead to and no other auxiliary: "which bin can batteries go
        // in", but not "where does a food can go".
        return words.subList(0, i).stream().anyMatch(AUXILIARIES::contains)
                || words.subList(i + 1, words.size()).stream().noneMatch(BARE_VERBS::contains);
    }

    private static Set<String> union(Set<String> a, Set<String> b) {
        return Stream.concat(a.stream(), b.stream()).collect(Collectors.toUnmodifiableSet());
    }

    /**
     * Lowercase and strip accents, so "Où" matches the stopword "ou". The
     * folded form is only ever used for the lookup; the original token is what
     * goes to the search, which folds accents itself (SortingSearchIndex).
     */
    private static String fold(String token) {
        String decomposed = Normalizer.normalize(token.toLowerCase(Locale.ROOT), Normalizer.Form.NFD);
        return DIACRITIC.matcher(decomposed).replaceAll("");
    }
}
