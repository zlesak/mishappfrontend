package cz.uhk.zlesak.threejslearningapp.common.logging;

import cz.uhk.zlesak.threejslearningapp.backend.service.CurrentUserProvider;
import org.springframework.aop.Advisor;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.aop.support.annotation.AnnotationMatchingPointcut;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Role;
import org.springframework.core.Ordered;

/** Puts {@link AuditedCallInterceptor} around the {@link Audited} methods. */
@Configuration(proxyBeanMethods = false)
class AuditConfig {

    /**
     * Outermost, so that it also sees the refusals of {@code @PreAuthorize}. The infrastructure role
     * is required: the proxy creator that method security registers ignores any other advisor.
     */
    @Bean
    @Role(BeanDefinition.ROLE_INFRASTRUCTURE)
    static Advisor auditedCallAdvisor(ObjectProvider<AuditLog> auditLog,
                                      ObjectProvider<CurrentUserProvider> currentUserProvider) {
        DefaultPointcutAdvisor advisor = new DefaultPointcutAdvisor(
                AnnotationMatchingPointcut.forMethodAnnotation(Audited.class),
                new AuditedCallInterceptor(auditLog, currentUserProvider));
        advisor.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return advisor;
    }
}
