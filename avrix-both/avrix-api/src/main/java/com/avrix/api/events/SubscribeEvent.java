package com.avrix.api.events;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a method as a subscriber to a named Avrix or Project Zomboid event.
 * Methods with a blank event name are not registered.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface SubscribeEvent {

    /**
     * Exact, case-sensitive event name. Leading and trailing whitespace is ignored.
     *
     * @return non-blank game or plugin event name
     */
    String value();

    /**
     * Execution priority. Higher values execute first.
     * Default is {@code 0}.
     *
     * @return listener priority
     */
    int priority() default 0;
}
