package cz.uhk.zlesak.threejslearningapp.components.inputs.files;

import com.vaadin.flow.component.upload.Upload;
import com.vaadin.flow.function.SerializableSupplier;
import com.vaadin.flow.server.HttpStatusCode;
import com.vaadin.flow.server.VaadinSession;
import com.vaadin.flow.server.streams.InMemoryUploadCallback;
import com.vaadin.flow.server.streams.InMemoryUploadHandler;
import com.vaadin.flow.server.streams.UploadEvent;
import com.vaadin.flow.server.streams.UploadResult;
import cz.uhk.zlesak.threejslearningapp.components.notifications.ErrorNotification;
import cz.uhk.zlesak.threejslearningapp.i18n.I18nAware;

import java.io.IOException;

/**
 * Receives uploaded files into memory and applies {@link UploadLimits} on the server.
 *
 * <p>Vaadin compares the declared size before it reads anything and counts the bytes while it reads,
 * so a request that declares no size or a false one stops at the limit as well.
 */
class LimitedUploadHandler extends InMemoryUploadHandler implements I18nAware {
    private final Upload upload;
    private final SerializableSupplier<String> refusal;

    /**
     * @param upload   the component the files belong to
     * @param refusal  why no further file can be taken now, or {@code null} if it can
     * @param callback receives each accepted file
     */
    LimitedUploadHandler(Upload upload, SerializableSupplier<String> refusal, InMemoryUploadCallback callback) {
        super(callback);
        this.upload = upload;
        this.refusal = refusal;
    }

    @Override
    public long getFileSizeMax() {
        return UploadLimits.MAX_FILE_BYTES;
    }

    @Override
    public long getRequestSizeMax() {
        return UploadLimits.MAX_REQUEST_BYTES;
    }

    /** The browser sends every file in a request of its own. */
    @Override
    public long getFileCountMax() {
        return 1;
    }

    @Override
    public void handleUploadRequest(UploadEvent event) throws IOException {
        String reason = refusalNow(event.getSession());
        if (reason != null) {
            event.reject(reason);
            return;
        }
        super.handleUploadRequest(event);
    }

    /** Uploads arrive without the session lock, which guards the state of the component. */
    private String refusalNow(VaadinSession session) {
        session.lock();
        try {
            return refusal.get();
        } finally {
            session.unlock();
        }
    }

    @Override
    public void responseHandled(UploadResult result) {
        super.responseHandled(result);
        // The exceptions for exceeded limits are not public in Vaadin, only their names are visible.
        String failure = result.exception() == null ? "" : result.exception().getClass().getSimpleName();
        if (failure.endsWith("LimitExceededException")) {
            // Vaadin answers 500, which the browser would report as a fault of the server.
            result.response().setStatus(HttpStatusCode.REQUEST_ENTITY_TOO_LARGE.getCode());
            tell(failure.contains("Count") ? text("upload.error.refused") : UploadLimits.fileTooBig(this));
        } else if (!result.rejectedFiles().isEmpty()) {
            tell(result.rejectedFiles().getFirst().reason());
        }
    }

    private void tell(String message) {
        upload.getUI().ifPresent(ui -> ui.access(() -> new ErrorNotification(message)));
    }
}
