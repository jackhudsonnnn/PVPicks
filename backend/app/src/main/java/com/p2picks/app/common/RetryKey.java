package com.p2picks.app.common;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * A write's {@code Idempotency-Key} header, checked before the controller runs: missing, empty or over 255 characters
 * is a 400 {@code bad_idempotency_key} ({@link ApiErrors#BAD_KEY}), so a controller only ever sees a usable key.
 */
@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.RUNTIME)
public @interface RetryKey {}
