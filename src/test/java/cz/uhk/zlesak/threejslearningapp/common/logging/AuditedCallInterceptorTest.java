package cz.uhk.zlesak.threejslearningapp.common.logging;

import cz.uhk.zlesak.threejslearningapp.backend.service.CurrentUserProvider;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.ObjectProvider;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** What the application's context cannot be made to do; everything else is in {@link AuditTrailTest}. */
class AuditedCallInterceptorTest {

    private static final Error BROKEN = new OutOfMemoryError("original");

    private final AuditLog auditLog = Mockito.mock(AuditLog.class);

    @Test
    void anAuditThatCannotBeWrittenDoesNotHideWhyTheCallFailed() {
        Mockito.doThrow(new IllegalStateException("audit is down"))
                .when(auditLog).failure(Mockito.any(), Mockito.any(), Mockito.any(), Mockito.any());

        assertThatThrownBy(() -> audited().delete("ch-1")).isSameAs(BROKEN);

        Mockito.verify(auditLog).failure(AuditLog.Action.DELETE, "chapter", "ch-1", "error");
    }

    @SuppressWarnings("unchecked")
    private Service audited() {
        ObjectProvider<AuditLog> provider = Mockito.mock(ObjectProvider.class);
        Mockito.when(provider.getObject()).thenReturn(auditLog);
        ProxyFactory factory = new ProxyFactory(new Service());
        factory.setProxyTargetClass(true);
        factory.addAdvice(new AuditedCallInterceptor(provider,
                (ObjectProvider<CurrentUserProvider>) Mockito.mock(ObjectProvider.class)));
        return (Service) factory.getProxy();
    }

    static class Service {
        @Audited(action = AuditLog.Action.DELETE, entityType = "chapter")
        void delete(String id) {
            throw BROKEN;
        }
    }
}
