package cz.uhk.zlesak.threejslearningapp.common.logging;

import cz.uhk.zlesak.threejslearningapp.backend.BackendException;
import cz.uhk.zlesak.threejslearningapp.backend.service.CurrentUserProvider;
import cz.uhk.zlesak.threejslearningapp.domain.common.AbstractEntity;
import cz.uhk.zlesak.threejslearningapp.domain.quiz.QuizSubmissionRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.aopalliance.intercept.MethodInterceptor;
import org.aopalliance.intercept.MethodInvocation;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;

import java.util.Objects;

/**
 * Records refused and failed calls of {@link Audited} methods and lets the exception through
 * untouched.
 *
 * <p>It wraps the {@code @PreAuthorize} check as well as the method, so a refusal is seen wherever it
 * comes from, and an attempt ends in one place, so it cannot be recorded twice. Reasons are fixed
 * codes: exception messages may quote names and other text a user wrote.
 *
 * <p>Two outcomes are left out on purpose. {@link BackendException.Validation} is the application
 * asking the user to correct their input, and {@link BackendException.NotFound} is a request with no
 * target; neither changed anything nor says anything about permissions. The exception is an
 * update whose own target is gone, which the services record themselves: only they can tell.
 */
@Slf4j
@RequiredArgsConstructor
class AuditedCallInterceptor implements MethodInterceptor {

    /** Resolved on first use: advisors are created before ordinary beans and must not drag them in. */
    private final ObjectProvider<AuditLog> auditLog;
    private final ObjectProvider<CurrentUserProvider> currentUserProvider;

    @Override
    public Object invoke(MethodInvocation invocation) throws Throwable {
        String idBefore = entityId(invocation.getArguments());
        try {
            return invocation.proceed();
        } catch (Throwable thrown) {
            try {
                record(invocation, idBefore, thrown);
            } catch (RuntimeException e) {
                // The caller has to learn why the call failed, not that the audit did.
                log.error("Could not write an audit entry", e);
            }
            throw thrown;
        }
    }

    private void record(MethodInvocation invocation, String idBefore, Throwable thrown) {
        Audited audited = invocation.getMethod().getAnnotation(Audited.class);
        String entityId = entityId(invocation.getArguments());
        // Something being created has an id only once it was stored, which can precede the failure.
        // One the caller sent along is not it.
        if (audited.action() == AuditLog.Action.CREATE && Objects.equals(entityId, idBefore)) {
            entityId = null;
        }

        if (thrown instanceof BackendException.Forbidden || thrown instanceof AccessDeniedException
                || thrown instanceof AuthenticationException) {
            auditLog.getObject().denied(audited.action(), audited.entityType(), entityId, denialReason(thrown));
            return;
        }
        // A read changes nothing, so only being refused one is of interest.
        if (audited.action() == AuditLog.Action.READ
                || thrown instanceof BackendException.Validation || thrown instanceof BackendException.NotFound) {
            return;
        }
        auditLog.getObject().failure(audited.action(), audited.entityType(), entityId,
                thrown instanceof BackendException.Conflict ? "conflict" : "error");
    }

    private String denialReason(Throwable thrown) {
        if (currentUserProvider.getObject().currentUserId() == null) {
            return "not-authenticated";
        }
        return thrown instanceof BackendException.Forbidden ? "not-owner" : "missing-role";
    }

    private static String entityId(Object[] arguments) {
        if (arguments.length == 0) {
            return null;
        }
        return switch (arguments[0]) {
            case String id -> id;
            case AbstractEntity entity -> entity.getId();
            case QuizSubmissionRequest submission -> submission.getQuizId();
            case null, default -> null;
        };
    }
}
