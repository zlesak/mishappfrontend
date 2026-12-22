package cz.uhk.zlesak.threejslearningapp.backend.web;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import cz.uhk.zlesak.threejslearningapp.backend.persistence.BinaryFileStore;
import cz.uhk.zlesak.threejslearningapp.domain.model.FileSenseType;
import cz.uhk.zlesak.threejslearningapp.domain.model.ModelFileEntity;
import cz.uhk.zlesak.threejslearningapp.domain.model.QuickModelEntity;
import cz.uhk.zlesak.threejslearningapp.testsupport.ModelCollectionFake;
import cz.uhk.zlesak.threejslearningapp.testsupport.OAuthTestConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;
import org.slf4j.LoggerFactory;
import org.slf4j.event.KeyValuePair;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.gridfs.GridFsResource;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * What the download endpoint hands out and what it refuses, over HTTP with the real security chain.
 * Only the two stores are replaced: GridFS by a mock and the model collection by a fake that holds
 * the documents as Mongo would and evaluates the real query against them.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@ActiveProfiles("test")
@Import(OAuthTestConfig.class)
class ModelDownloadAccessTest {

    private static final String ROOT = "6a6b821c95b2ddc6bb4aa801";
    private static final String MAIN_TEXTURE = "6a6b821c95b2ddc6bb4aa802";
    private static final String OTHER_TEXTURE = "6a6b821c95b2ddc6bb4aa803";
    private static final String CSV = "6a6b821c95b2ddc6bb4aa804";
    private static final String BACKGROUND = "6a6b821c95b2ddc6bb4aa805";
    private static final String ORPHAN = "6a6b821c95b2ddc6bb4aa8ff";
    private static final String MISSING = "6a6b821c95b2ddc6bb4aa8d1";

    @Autowired
    WebApplicationContext context;
    @MockitoBean
    BinaryFileStore binaryFileStore;
    @MockitoSpyBean
    MongoTemplate mongoTemplate;

    private final ListAppender<ILoggingEvent> audit = new ListAppender<>();
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() throws IOException {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();

        new ModelCollectionFake(mongoTemplate).put(QuickModelEntity.builder()
                .id("6a6b821c95b2ddc6bb4aa700")
                .name("Lebka")
                .model(file(ROOT, FileSenseType.MODEL,
                        file(MAIN_TEXTURE, FileSenseType.MAIN_TEXTURE),
                        file(OTHER_TEXTURE, FileSenseType.OTHER_TEXTURE, file(CSV, FileSenseType.CSV_FILE)),
                        file(BACKGROUND, FileSenseType.BACKGROUND_IMAGE)))
                .build());
        for (String stored : List.of(ROOT, MAIN_TEXTURE, OTHER_TEXTURE, CSV, BACKGROUND, ORPHAN)) {
            store(stored);
        }

        audit.start();
        auditLogger().addAppender(audit);
    }

    @AfterEach
    void detachAudit() {
        auditLogger().detachAppender(audit);
    }

    @ParameterizedTest
    @ValueSource(strings = {ROOT, MAIN_TEXTURE, OTHER_TEXTURE, CSV, BACKGROUND})
    void servesEveryFileOfAStoredModel(String fileId) throws Exception {
        MockHttpServletResponse response = downloadAsStudent(fileId);

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentAsString()).isEqualTo("content of " + fileId);
        assertThat(audit.list).isEmpty();
    }

    @Test
    void refusesAStoredFileThatBelongsToNoModelExactlyLikeAMissingOne() throws Exception {
        MockHttpServletResponse refused = downloadAsStudent(ORPHAN);
        MockHttpServletResponse missing = downloadAsStudent(MISSING);

        assertThat(refused.getStatus()).isEqualTo(404);
        assertThat(missing.getStatus()).isEqualTo(404);
        // Apart from the id the caller sent, nothing may tell the two apart.
        assertThat(refused.getContentAsString().replace(ORPHAN, "ID"))
                .isEqualTo(missing.getContentAsString().replace(MISSING, "ID"));
        assertThat(comparableHeaders(refused)).isEqualTo(comparableHeaders(missing));
    }

    @Test
    void recordsTheRefusalOfAStoredFile() throws Exception {
        downloadAsStudent(ORPHAN);

        assertThat(audit.list).singleElement().satisfies(entry ->
                assertThat(fields(entry))
                        .containsEntry("event.action", "download")
                        .containsEntry("event.outcome", "denied")
                        .containsEntry("mish.reason", "not-in-model")
                        .containsEntry("mish.entity.id", ORPHAN));
    }

    @ParameterizedTest
    @ValueSource(strings = {MISSING, "abc"})
    void doesNotRecordARequestForAFileThatIsNotThere(String fileId) throws Exception {
        assertThat(downloadAsStudent(fileId).getStatus()).isEqualTo(404);

        assertThat(audit.list).isEmpty();
    }

    @Test
    void refusesAMalformedIdBeforeAskingAnyStore() throws Exception {
        assertThat(downloadAsStudent("abc$def").getStatus()).isEqualTo(400);

        Mockito.verifyNoInteractions(binaryFileStore);
    }

    @Test
    void sendsAnAnonymousCallerToSignInEvenForAFileOfAModel() throws Exception {
        MockHttpServletResponse response = mockMvc.perform(get("/api/model/download/{id}", ROOT))
                .andReturn().getResponse();

        assertThat(response.getStatus()).isEqualTo(302);
        assertThat(response.getRedirectedUrl()).contains("/oauth2/authorization/");
        assertThat(response.getContentAsString()).isEmpty();
    }

    private MockHttpServletResponse downloadAsStudent(String fileId) throws Exception {
        return mockMvc.perform(get("/api/model/download/{id}", fileId).with(user("bart").roles("STUDENT")))
                .andReturn().getResponse();
    }

    private void store(String fileId) throws IOException {
        byte[] content = ("content of " + fileId).getBytes();
        GridFsResource resource = Mockito.mock(GridFsResource.class);
        Mockito.when(resource.getFilename()).thenReturn("file.bin");
        Mockito.when(resource.getContentType()).thenReturn("application/octet-stream");
        Mockito.when(resource.contentLength()).thenReturn((long) content.length);
        Mockito.when(resource.getInputStream()).thenReturn(new ByteArrayInputStream(content));
        Mockito.when(binaryFileStore.find(fileId)).thenReturn(resource);
        Mockito.when(binaryFileStore.exists(fileId)).thenReturn(true);
    }

    /** Headers without the trace id, which differs for every request. */
    private static Map<String, List<Object>> comparableHeaders(MockHttpServletResponse response) {
        return response.getHeaderNames().stream()
                .filter(name -> !name.equalsIgnoreCase("X-Request-Id"))
                .collect(Collectors.toMap(name -> name, response::getHeaderValues));
    }

    private static Map<String, String> fields(ILoggingEvent entry) {
        return entry.getKeyValuePairs().stream()
                .collect(Collectors.toMap((KeyValuePair pair) -> pair.key, pair -> String.valueOf(pair.value)));
    }

    private static Logger auditLogger() {
        return (Logger) LoggerFactory.getLogger("mish.audit");
    }

    private static ModelFileEntity file(String id, FileSenseType type, ModelFileEntity... related) {
        return ModelFileEntity.builder().id(id).name(id).senseType(type).related(List.of(related)).build();
    }
}
