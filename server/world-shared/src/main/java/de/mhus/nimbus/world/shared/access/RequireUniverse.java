package de.mhus.nimbus.world.shared.access;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Only the universe server may call the endpoint, authenticated by its own bearer token.
 * No user gets in, not even a sector admin: these endpoints act in the name of any user.
 */
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
public @interface RequireUniverse {}
