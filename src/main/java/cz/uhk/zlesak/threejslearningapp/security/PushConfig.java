package cz.uhk.zlesak.threejslearningapp.security;

import com.vaadin.flow.spring.SpringServlet;
import org.atmosphere.cpr.Action;
import org.atmosphere.cpr.ApplicationConfig;
import org.atmosphere.cpr.AtmosphereInterceptorAdapter;
import org.atmosphere.cpr.AtmosphereResource;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Makes the push channel one-way: from the server to the browser.
 *
 * <p>The browser sends its messages in ordinary requests ({@code Transport.WEBSOCKET_XHR} on the
 * application class), where {@link LargeRequestFilter} and Vaadin limit their size. Nothing uses the
 * other direction of the push connection, so what arrives there is dropped. With
 * {@code Transport.WEBSOCKET} the browser would use it and the application would stop responding.
 */
@Configuration
class PushConfig {

    @Bean
    static BeanPostProcessor oneWayPush() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessBeforeInitialization(Object bean, String beanName) {
                if (bean instanceof ServletRegistrationBean<?> registration
                        && registration.getServlet() instanceof SpringServlet) {
                    // Atmosphere, which runs the push channel, is set up from the servlet's parameters.
                    registration.addInitParameter(ApplicationConfig.ATMOSPHERE_INTERCEPTORS,
                            DropIncomingMessages.class.getName());
                }
                return bean;
            }
        };
    }

    /** Created by Atmosphere, hence public. */
    public static class DropIncomingMessages extends AtmosphereInterceptorAdapter {

        @Override
        public Action inspect(AtmosphereResource connection) {
            // Opening the connection is a GET; Atmosphere presents every message on it as a POST.
            boolean message = connection.transport() == AtmosphereResource.TRANSPORT.WEBSOCKET
                    && "POST".equals(connection.getRequest().getMethod());
            return message ? Action.CANCELLED : Action.CONTINUE;
        }

        @Override
        public PRIORITY priority() {
            return PRIORITY.FIRST_BEFORE_DEFAULT;
        }
    }
}
