package com.p2picks.app.common;

/**
 * One form field's limits with the sentence a player sees when an entry breaks one. The server checks with the rule
 * and {@code GET /config} sends every rule ({@link FormRules}) for the app's live hints, so the numbers and the
 * wording live in one place.
 */
public sealed interface FormRule permits TextRule, OptionsRule {}
