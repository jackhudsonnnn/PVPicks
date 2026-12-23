/**
 * Starting points at a table: each member's points, the host's top-ups, standings recorded by Settle table, leaving
 * and removal, and the host's Settled ticks.
 *
 * <p>Public types in this package are the module API; everything else is package-private.
 */
@org.springframework.modulith.ApplicationModule(allowedDependencies = {"chat", "common", "security"})
package com.p2picks.app.points;
