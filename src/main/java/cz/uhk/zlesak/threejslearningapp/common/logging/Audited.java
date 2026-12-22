package cz.uhk.zlesak.threejslearningapp.common.logging;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a service method whose unsuccessful attempts belong in the audit trail. The entry is written
 * by {@link AuditedCallInterceptor}; the method itself records only what the exception does not
 * tell: its success, with the name and id of what it stored, and an update whose target is gone.
 *
 * <p>The id of the target is taken from the first argument. Do not put it on a method that another
 * audited method calls: the same attempt would be recorded twice.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface Audited {

    /** What the method attempts to do. */
    AuditLog.Action action();

    /** Kind of entity it does it to, e.g. {@code chapter}. */
    String entityType();
}
