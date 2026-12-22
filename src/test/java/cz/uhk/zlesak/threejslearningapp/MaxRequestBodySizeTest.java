package cz.uhk.zlesak.threejslearningapp;

import com.vaadin.flow.server.VaadinService;
import cz.uhk.zlesak.threejslearningapp.components.inputs.files.UploadLimits;
import cz.uhk.zlesak.threejslearningapp.testsupport.KaribuSpringTestSupport;
import cz.uhk.zlesak.threejslearningapp.testsupport.OAuthTestConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The editor sends a whole chapter, images included, in one Vaadin request. Flow refuses a request over
 * its limit before any of our code runs, so the author presses save and nothing happens. This reads the
 * limit the running servlet uses, not the property, so a renamed or ignored property fails too.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@ActiveProfiles("test")
@Import(OAuthTestConfig.class)
class MaxRequestBodySizeTest {
    /** The largest ZIP the chapter import accepts. */
    private static final long LARGEST_IMPORT_BYTES = UploadLimits.MAX_FILE_BYTES;

    @Autowired
    private ApplicationContext applicationContext;

    @BeforeEach
    void setUp() {
        KaribuSpringTestSupport.setUp(applicationContext);
    }

    @AfterEach
    void tearDown() {
        KaribuSpringTestSupport.tearDown();
    }

    @Test
    void theLargestImportedChapterFitsIntoOneRequest() {
        long asBase64 = (LARGEST_IMPORT_BYTES + 2) / 3 * 4;

        assertTrue(effectiveLimit() > asBase64,
                "Limit " + effectiveLimit() + " does not fit an imported chapter of " + asBase64 + " characters");
    }

    @Test
    void theLimitIsOnAndBelowTheOneOfTheGateway() throws IOException {
        Matcher gateway = Pattern.compile("client_max_body_size\\s+(\\d+)M;")
                .matcher(Files.readString(Path.of("infra/nginx/nginx.conf")));
        assertTrue(gateway.find(), "The gateway no longer states its limit in megabytes");
        long gatewayBytes = Long.parseLong(gateway.group(1)) * 1024 * 1024;

        assertTrue(effectiveLimit() > 0, "The limit is switched off");
        assertTrue(effectiveLimit() < gatewayBytes, "Limit " + effectiveLimit() + " is above the gateway's");
    }

    private static long effectiveLimit() {
        return VaadinService.getCurrent().getDeploymentConfiguration().getMaxRequestBodySize();
    }
}
