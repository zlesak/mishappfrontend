package cz.uhk.zlesak.threejslearningapp.security;

import com.vaadin.flow.component.page.Push;
import com.vaadin.flow.server.communication.JSR356WebsocketInitializer;
import com.vaadin.flow.shared.ui.Transport;
import com.vaadin.flow.spring.SpringServlet;
import cz.uhk.zlesak.threejslearningapp.MishAppFrontendApplication;
import cz.uhk.zlesak.threejslearningapp.testsupport.OAuthTestConfig;
import org.atmosphere.cpr.Action;
import org.atmosphere.cpr.AtmosphereFramework;
import org.atmosphere.cpr.AtmosphereResource;
import org.atmosphere.cpr.AtmosphereResource.TRANSPORT;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockServletContext;
import org.springframework.test.context.ActiveProfiles;

import jakarta.servlet.ServletRegistration;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@ActiveProfiles("test")
@Import(OAuthTestConfig.class)
class PushConfigTest {
    @Autowired
    private ServletRegistrationBean<SpringServlet> vaadin;

    /** Sets up the push channel from the registered servlet the way Vaadin does when it starts. */
    @Test
    void vaadinSetsThePushChannelUpWithTheInterceptor() {
        ServletRegistration registration = mock(ServletRegistration.class);
        Map<String, String> parameters = vaadin.getInitParameters();
        when(registration.getName()).thenReturn("springServlet");
        when(registration.getInitParameters()).thenReturn(parameters);
        when(registration.getInitParameter(org.mockito.ArgumentMatchers.anyString()))
                .thenAnswer(call -> parameters.get(call.<String>getArgument(0)));
        MockServletContext context = new MockServletContext();

        JSR356WebsocketInitializer.initAtmosphereForVaadinServlet(registration, context);

        AtmosphereFramework push = (AtmosphereFramework) context
                .getAttribute(JSR356WebsocketInitializer.getAttributeName("springServlet"));
        try {
            assertTrue(push.interceptors().stream()
                    .anyMatch(PushConfig.DropIncomingMessages.class::isInstance), push.interceptors().toString());
        } finally {
            push.destroy();
        }
    }

    @Test
    void onlyMessagesFromTheBrowserAreDropped() {
        assertEquals(Action.TYPE.CANCELLED, inspect(TRANSPORT.WEBSOCKET, "POST"));
        assertEquals(Action.TYPE.CONTINUE, inspect(TRANSPORT.WEBSOCKET, "GET"));
        assertEquals(Action.TYPE.CONTINUE, inspect(TRANSPORT.LONG_POLLING, "GET"));
        assertEquals(Action.TYPE.CONTINUE, inspect(TRANSPORT.LONG_POLLING, "POST"));
    }

    /** With another transport the browser would send its messages where they are dropped. */
    @Test
    void theBrowserSendsItsMessagesInRequests() {
        assertEquals(Transport.WEBSOCKET_XHR,
                MishAppFrontendApplication.class.getAnnotation(Push.class).transport());
    }

    private static Action.TYPE inspect(TRANSPORT transport, String method) {
        AtmosphereResource connection = mock(AtmosphereResource.class, RETURNS_DEEP_STUBS);
        when(connection.transport()).thenReturn(transport);
        when(connection.getRequest().getMethod()).thenReturn(method);
        return new PushConfig.DropIncomingMessages().inspect(connection).type();
    }
}
