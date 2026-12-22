package cz.uhk.zlesak.threejslearningapp.security;

import cz.uhk.zlesak.threejslearningapp.testsupport.OAuthTestConfig;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.servlet.filter.OrderedFormContentFilter;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.annotation.AnnotationAwareOrderComparator;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.context.WebApplicationContext;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Runs the filter the application registered, on requests that never saw a browser. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@ActiveProfiles("test")
@Import(OAuthTestConfig.class)
class LargeRequestFilterTest {
    private static final int LIMIT = 1024 * 1024;

    @Autowired
    private WebApplicationContext context;

    @Test
    void withoutSignInOnlySmallMessagesGetThrough() throws Exception {
        assertEquals(200, send(message(LIMIT)));
        // Not 413: a teacher whose session ran out would read that the file is too large.
        assertEquals(403, send(post(LIMIT + 1)));
    }

    @Test
    void anExpiredSessionIsReportedTheWayVaadinDoesIt() throws Exception {
        // The author of a large chapter whose session ran out has to be sent to sign in again.
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter().doFilter(message(12 * LIMIT), response, chain);

        assertNull(chain.getRequest());
        assertEquals(200, response.getStatus());
        assertTrue(response.getContentAsString().contains("\"sessionExpired\":true"), response.getContentAsString());
        assertTrue(response.getContentType().startsWith("application/json"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"ROLE_TEACHER", "ROLE_ADMIN", "ROLE_ADMINISTRATOR"})
    void whoeverEditsContentMaySendALargeMessage(String role) throws Exception {
        assertEquals(200, send(signedIn(message(100 * LIMIT), role)));
    }

    @Test
    void aStudentMayNot() throws Exception {
        assertEquals(200, send(signedIn(message(LIMIT), "ROLE_STUDENT")));
        assertEquals(413, send(signedIn(message(LIMIT + 1), "ROLE_STUDENT")));
        assertEquals(413, send(signedIn(post(LIMIT + 1), "ROLE_STUDENT")));
    }

    @Test
    void aBodyOfUnknownLengthIsForContentEditorsOnly() throws Exception {
        assertEquals(411, send(chunked()));
        assertEquals(411, send(signedIn(chunked(), "ROLE_STUDENT")));
        assertEquals(200, send(signedIn(chunked(), "ROLE_TEACHER")));
    }

    @Test
    void aRequestWithoutABodyIsLeftAlone() throws Exception {
        assertEquals(200, send(new MockHttpServletRequest("GET", "/")));
    }

    /** The security filters are not the first ones that may read the body. */
    @Test
    void itRunsBeforeAnythingThatReadsTheBody() {
        List<Object> order = context.getBeansOfType(Filter.class).values().stream()
                .sorted(AnnotationAwareOrderComparator.INSTANCE).map(Object.class::cast).toList();
        int reader = order.indexOf(context.getBean(OrderedFormContentFilter.class));

        assertTrue(reader >= 0);
        assertTrue(order.indexOf(filter()) < reader);
    }

    private Filter filter() {
        return context.getBean("largeRequestFilter", Filter.class);
    }

    private int send(MockHttpServletRequest request) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter().doFilter(request, response, chain);
        assertEquals(response.getStatus() == 200, chain.getRequest() != null);
        return response.getStatus();
    }

    private static MockHttpServletRequest message(int length) {
        MockHttpServletRequest request = post(length);
        request.setQueryString("v-r=uidl&v-uiId=0");
        return request;
    }

    private static MockHttpServletRequest post(int length) {
        return new MockHttpServletRequest("POST", "/") {
            @Override
            public long getContentLengthLong() {
                return length;
            }
        };
    }

    private static MockHttpServletRequest chunked() {
        MockHttpServletRequest request = post(-1);
        request.addHeader("Transfer-Encoding", "chunked");
        return request;
    }

    private static MockHttpServletRequest signedIn(MockHttpServletRequest request, String role) {
        request.getSession().setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
                new SecurityContextImpl(new UsernamePasswordAuthenticationToken("someone", "",
                        AuthorityUtils.createAuthorityList(role))));
        return request;
    }
}
