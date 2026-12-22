package cz.uhk.zlesak.threejslearningapp.components.inputs.files;

import com.github.mvysny.kaributesting.v10.MockVaadin;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.notification.Notification;
import com.vaadin.flow.component.upload.FileRemovedEvent;
import com.vaadin.flow.component.upload.Upload;
import com.vaadin.flow.component.ComponentUtil;
import com.vaadin.flow.server.VaadinServletRequest;
import com.vaadin.flow.server.VaadinServletResponse;
import com.vaadin.flow.server.VaadinServletService;
import com.vaadin.flow.server.VaadinSession;
import com.vaadin.flow.server.communication.StreamRequestHandler;
import cz.uhk.zlesak.threejslearningapp.common.InputStreamMultipartFile;
import cz.uhk.zlesak.threejslearningapp.components.editors.EditorJs;
import cz.uhk.zlesak.threejslearningapp.components.forms.ModelUploadForm;
import cz.uhk.zlesak.threejslearningapp.testsupport.KaribuSpringTestSupport;
import cz.uhk.zlesak.threejslearningapp.testsupport.OAuthTestConfig;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.Part;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockPart;
import org.springframework.test.context.ActiveProfiles;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * The limits as the server applies them. Requests go straight to the address the upload component
 * registered, the way Vaadin receives them, so nothing the browser checks is involved.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@ActiveProfiles("test")
@Import(OAuthTestConfig.class)
class UploadServerLimitsTest {
    private static final int LARGEST_FILE = 50 * 1024 * 1024;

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
    void theLargestFileIsAccepted() throws Exception {
        FileUpload upload = attach(new FileUpload(List.of(".glb"), true, false));

        assertEquals(200, send(upload, new Body("organ.glb", LARGEST_FILE, LARGEST_FILE)));

        assertEquals(LARGEST_FILE, upload.getUploadedFiles().getFirst().getSize());
        assertEquals("", notifications());
    }

    @Test
    void aLargerFileIsRefusedWithoutReadingItAndTheUserIsTold() throws Exception {
        FileUpload upload = attach(new FileUpload(List.of(".glb"), true, false));
        Body body = new Body("organ.glb", LARGEST_FILE + 1, LARGEST_FILE + 1);

        assertEquals(413, send(upload, body));

        assertEquals(0, body.read);
        assertEquals(0, upload.getUploadedFiles().size());
        assertEquals("Soubor je příliš velký. Největší povolená velikost je 50 MB.", notifications());
    }

    @Test
    void aFileWithoutADeclaredSizeIsReadOnlyUpToTheLimit() throws Exception {
        assertStopsAtTheLimit(new Body("organ.glb", 60 * 1024 * 1024, -1));
    }

    @Test
    void aFileWithAFalseSizeIsReadOnlyUpToTheLimit() throws Exception {
        assertStopsAtTheLimit(new Body("organ.glb", 60 * 1024 * 1024, 10));
    }

    private void assertStopsAtTheLimit(Body body) throws Exception {
        FileUpload upload = attach(new FileUpload(List.of(".glb"), true, false));

        assertEquals(413, send(upload, body));

        assertTrue(body.read <= LARGEST_FILE + 64 * 1024, "Read " + body.read + " bytes");
        assertEquals(0, upload.getUploadedFiles().size());
    }

    @Test
    void theDropZoneAndTheChapterImportHaveTheSameLimit() throws Exception {
        AtomicInteger routed = new AtomicInteger();
        ModelFilesDropZone dropZone = attach(new ModelFilesDropZone((name, file) -> routed.incrementAndGet()));
        MoodleZipFileUpload chapterImport = attach(new MoodleZipFileUpload(mock(EditorJs.class), new Button()));

        assertEquals(413, send(dropZone, new Body("organ.glb", LARGEST_FILE + 1, LARGEST_FILE + 1)));
        assertEquals(413, send(chapterImport, new Body("kapitola.zip", LARGEST_FILE + 1, LARGEST_FILE + 1)));

        assertEquals(0, routed.get());
        assertEquals(0, chapterImport.getUploadedFiles().size());
        assertEquals(LARGEST_FILE, dropZone.getMaxFileSize());
        assertEquals(LARGEST_FILE, chapterImport.getMaxFileSize());
    }

    @Test
    void aFormWithALargerFileOrSeveralFilesIsRefused() throws Exception {
        FileUpload upload = attach(new FileUpload(List.of(".jpg"), false, false));

        assertEquals(413, sendForm(upload, new MockPart("file", "a.jpg", new byte[LARGEST_FILE + 1])));
        assertEquals(413, sendForm(upload, new MockPart("file", "a.jpg", new byte[1]),
                new MockPart("file", "b.jpg", new byte[1])));
        assertEquals(0, upload.getUploadedFiles().size());

        assertEquals(200, sendForm(upload, new MockPart("file", "a.jpg", new byte[1])));
        assertEquals(1, upload.getUploadedFiles().size());
    }

    @Test
    void aFieldForOneFileTakesASecondOneOnlyAfterTheFirstIsRemoved() throws Exception {
        FileUpload upload = attach(new FileUpload(List.of(".glb"), true, false));
        assertEquals(200, send(upload, new Body("first.glb", 10, 10)));
        Body second = new Body("second.glb", 10, 10);

        assertEquals(422, send(upload, second));

        assertEquals(0, second.read);
        assertEquals(1, upload.getUploadedFiles().size());
        assertEquals("Další soubor už sem nahrát nejde. Největší povolený počet je 1.", notifications());

        ComponentUtil.fireEvent(upload, new FileRemovedEvent(upload, "first.glb"));
        assertEquals(200, send(upload, new Body("second.glb", 10, 10)));
        assertEquals("second.glb", upload.getUploadedFiles().getFirst().getOriginalFilename());
    }

    @Test
    void uploadsRunningAtOnceDoNotOverfillAField() throws Exception {
        FileUpload upload = attach(new FileUpload(List.of(".jpg"), false, false));
        for (int i = 0; i < 49; i++) {
            upload.addPrefilledFile(new InputStreamMultipartFile(null, i + ".jpg", null));
        }
        Body slower = new Body("slower.jpg", 10, 10);
        slower.whileReading = () -> assertEquals(200, send(upload, new Body("faster.jpg", 10, 10)));

        send(upload, slower);

        assertEquals(50, upload.getUploadedFiles().size());
        assertEquals("faster.jpg", upload.getUploadedFiles().getLast().getOriginalFilename());
        assertEquals("Další soubor už sem nahrát nejde. Největší povolený počet je 50.", notifications());
    }

    @Test
    void aFieldForSeveralFilesTakesFifty() throws Exception {
        FileUpload upload = attach(new FileUpload(List.of(".jpg"), false, false));
        for (int i = 0; i < 50; i++) {
            assertEquals(200, send(upload, new Body(i + ".jpg", 1, 1)));
        }

        assertEquals(422, send(upload, new Body("51.jpg", 1, 1)));

        assertEquals(50, upload.getUploadedFiles().size());
        assertEquals(50, upload.getMaxFiles());
    }

    @Test
    void theDropZoneDoesNotOverfillAField() throws Exception {
        ModelUploadForm form = attach(new ModelUploadForm());
        for (int i = 0; i < 51; i++) {
            assertEquals(200, send(form.getDropZone(), new Body(i + ".jpg", 1, 1)));
        }
        assertEquals("", notifications());

        assertEquals(200, send(form.getDropZone(), new Body("navic.jpg", 1, 1)));

        assertEquals(1, form.getMainTextureFileUpload().getUploadedFiles().size());
        assertEquals(50, form.getOtherTexturesFileUpload().getUploadedFiles().size());
        assertEquals("Soubor navic.jpg nebyl zařazen, další už přidat nejde. Největší povolený počet je 50.",
                notifications());
    }

    private static <T extends com.vaadin.flow.component.Component> T attach(T component) {
        UI.getCurrent().add(component);
        MockVaadin.clientRoundtrip();
        return component;
    }

    private static int send(Upload upload, Body body) throws Exception {
        return handle(upload, body);
    }

    private static int sendForm(Upload upload, Part... parts) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest() {
            @Override
            public long getContentLengthLong() {
                return Arrays.stream(parts).mapToLong(Part::getSize).sum();
            }
        };
        request.setContentType("multipart/form-data; boundary=x");
        for (Part part : parts) {
            request.addPart(part);
        }
        return handle(upload, request);
    }

    private static int handle(Upload upload, MockHttpServletRequest request) throws Exception {
        VaadinSession session = VaadinSession.getCurrent();
        VaadinServletService service = (VaadinServletService) session.getService();
        request.setMethod("POST");
        request.setPathInfo("/" + upload.getElement().getAttribute("target"));
        MockHttpServletResponse response = new MockHttpServletResponse();

        // Vaadin receives an upload without holding the session.
        session.unlock();
        try {
            assertTrue(new StreamRequestHandler().handleRequest(session,
                    new VaadinServletRequest(request, service), new VaadinServletResponse(response, service)));
        } finally {
            session.lock();
        }
        MockVaadin.clientRoundtrip();
        return response.getStatus();
    }

    private static String notifications() {
        return UI.getCurrent().getChildren()
                .filter(Notification.class::isInstance)
                .map(notification -> notification.getElement().getProperty("text"))
                .collect(Collectors.joining("|"));
    }

    /** A file sent as the plain request body; it is generated while read, and counts how much was taken. */
    private static final class Body extends MockHttpServletRequest {
        private final long declared;
        private final long size;
        private long read;
        private Executable whileReading;

        private Body(String fileName, long size, long declared) {
            this.size = size;
            this.declared = declared;
            addHeader("X-Filename", fileName);
            setContentType("application/octet-stream");
        }

        @Override
        public long getContentLengthLong() {
            return declared;
        }

        @Override
        public ServletInputStream getInputStream() {
            if (whileReading != null) {
                VaadinSession session = VaadinSession.getCurrent();
                session.lock();
                try {
                    whileReading.execute();
                } catch (Throwable e) {
                    throw new IllegalStateException(e);
                } finally {
                    session.unlock();
                }
            }
            return new ServletInputStream() {
                @Override
                public int read() {
                    return read < size ? (int) (0 * read++) : -1;
                }

                @Override
                public int read(byte[] target, int offset, int length) {
                    if (read >= size) {
                        return -1;
                    }
                    int count = (int) Math.min(length, size - read);
                    read += count;
                    return count;
                }

                @Override
                public boolean isFinished() {
                    return read >= size;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener listener) {
                    throw new UnsupportedOperationException();
                }
            };
        }
    }
}
