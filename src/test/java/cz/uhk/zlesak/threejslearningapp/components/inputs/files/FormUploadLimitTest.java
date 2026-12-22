package cz.uhk.zlesak.threejslearningapp.components.inputs.files;

import cz.uhk.zlesak.threejslearningapp.testsupport.OAuthTestConfig;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.Ordered;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.context.ActiveProfiles;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Socket;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * A file sent as a form is read by the web server before the upload handler sees it, and the web
 * server has limits of its own. This asks the running server, because their source is easy to miss:
 * requests for Vaadin pass through Spring's servlet first, and that one's limits apply.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Import({OAuthTestConfig.class, FormUploadLimitTest.SignedInTeacher.class})
class FormUploadLimitTest {
    private static final String BEFORE_FILE = "--x\r\nContent-Disposition: form-data; name=\"file\"; "
            + "filename=\"model.glb\"\r\nContent-Type: application/octet-stream\r\n\r\n";
    private static final String AFTER_FILE = "\r\n--x--\r\n";

    @LocalServerPort
    private int port;

    @Test
    void theLargestAllowedFileGetsPastTheWebServer() throws IOException {
        // No such upload field exists, so the application refuses even a small form, but with its own answer.
        int applicationsAnswer = sendForm(1000, true);
        assertNotEquals(413, applicationsAnswer);

        assertEquals(applicationsAnswer, sendForm(2 * 1024 * 1024, true));
        assertEquals(applicationsAnswer, sendForm(UploadLimits.MAX_FILE_BYTES, true));
    }

    @Test
    void aFormOverTheRequestLimitIsRefusedFromItsLength() throws IOException {
        assertEquals(413, sendForm(Math.toIntExact(UploadLimits.MAX_REQUEST_BYTES), false));
    }

    /** @param withBody false sends the headers only, so an answer means the server did not wait for the rest */
    private int sendForm(int fileBytes, boolean withBody) throws IOException {
        try (Socket socket = new Socket("localhost", port)) {
            socket.setSoTimeout(30_000);
            OutputStream out = socket.getOutputStream();
            out.write(("POST /VAADIN/dynamic/resource/0/none/upload HTTP/1.1\r\nHost: localhost\r\n"
                    + "Connection: close\r\nContent-Type: multipart/form-data; boundary=x\r\nContent-Length: "
                    + ((long) BEFORE_FILE.length() + fileBytes + AFTER_FILE.length()) + "\r\n\r\n").getBytes(US_ASCII));
            if (withBody) {
                out.write(BEFORE_FILE.getBytes(US_ASCII));
                out.write(new byte[fileBytes]);
                out.write(AFTER_FILE.getBytes(US_ASCII));
            }
            out.flush();
            String statusLine = new BufferedReader(new InputStreamReader(socket.getInputStream(), US_ASCII)).readLine();
            return Integer.parseInt(statusLine.split(" ")[1]);
        }
    }

    @TestConfiguration
    static class SignedInTeacher {
        @Bean
        FilterRegistrationBean<Filter> signIn() {
            FilterRegistrationBean<Filter> registration = new FilterRegistrationBean<>((request, response, chain) -> {
                ((HttpServletRequest) request).getSession().setAttribute(
                        HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
                        new SecurityContextImpl(new UsernamePasswordAuthenticationToken("teacher", "",
                                AuthorityUtils.createAuthorityList("ROLE_TEACHER"))));
                chain.doFilter(request, response);
            });
            registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
            return registration;
        }
    }
}
