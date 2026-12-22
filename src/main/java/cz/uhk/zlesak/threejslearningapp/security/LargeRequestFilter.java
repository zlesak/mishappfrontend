package cz.uhk.zlesak.threejslearningapp.security;

import com.vaadin.flow.server.VaadinService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Set;

/**
 * Lets only the people who edit content send large requests.
 *
 * <p>A chapter is saved in one message with its images inside, so the application has to accept
 * messages of up to {@code vaadin.maxRequestBodySize}. Nobody but a teacher or an administrator has
 * anything that large to send: what a visitor or a student sends is a few kilobytes.
 *
 * <p>The limit is per request, not per address, because a whole class may share one.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20) // ahead of every filter that may read the body
public class LargeRequestFilter extends OncePerRequestFilter {
    static final long SMALL_REQUEST_BYTES = 1024 * 1024;

    /** The roles that open the chapter, model and quiz editors and the documentation editor. */
    private static final Set<String> CONTENT_EDITORS = Set.of("ROLE_TEACHER", "ROLE_ADMIN", "ROLE_ADMINISTRATOR");

    private final SecurityContextRepository signedInUsers = new HttpSessionSecurityContextRepository();

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        // Browsers always state the length; without it there is nothing to compare.
        boolean unknownLength = request.getHeader(HttpHeaders.TRANSFER_ENCODING) != null;
        if (!unknownLength && request.getContentLengthLong() <= SMALL_REQUEST_BYTES) {
            chain.doFilter(request, response);
            return;
        }

        // The security filters come later, so the user is looked up in the session here.
        Authentication user = signedInUsers.loadDeferredContext(request).get().getAuthentication();
        if (user != null && user.getAuthorities().stream()
                .anyMatch(authority -> CONTENT_EDITORS.contains(authority.getAuthority()))) {
            chain.doFilter(request, response);
        } else if (unknownLength) {
            response.setStatus(HttpServletResponse.SC_LENGTH_REQUIRED);
        } else if (user == null && isVaadinMessage(request)) {
            // Most likely an author whose session ran out while writing. This is Vaadin's own answer to
            // that; an error status would leave them pressing save with nothing happening.
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write(VaadinService.createSessionExpiredJSON(false));
        } else if (user == null) {
            // The session may have run out here too. An upload field takes 413 for a file that is too
            // large; for this status it says to sign in again.
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        } else {
            response.setStatus(HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE);
        }
    }

    /** From the query string, because asking for a parameter may read the body. */
    private static boolean isVaadinMessage(HttpServletRequest request) {
        String query = request.getQueryString();
        return query != null && query.contains("v-r=uidl");
    }
}
