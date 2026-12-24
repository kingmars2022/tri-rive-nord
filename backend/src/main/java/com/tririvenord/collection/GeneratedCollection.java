package com.tririvenord.collection;

import java.time.LocalDate;

/**
 * A collection produced from a rule, and which occurrence of it this is.
 *
 * @param scheduledDate the day the rule put it on, before any holiday moved it
 */
public record GeneratedCollection(CollectionEvent event, Long ruleId, LocalDate scheduledDate) {
}
