package com.tririvenord.collection;

import java.time.LocalDate;

/** One occurrence of a rule, named by the day the rule put it on. */
public record RuleOccurrence(Long ruleId, LocalDate scheduledDate) {
}
