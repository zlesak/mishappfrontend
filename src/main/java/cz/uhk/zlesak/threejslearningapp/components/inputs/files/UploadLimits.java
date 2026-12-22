package cz.uhk.zlesak.threejslearningapp.components.inputs.files;

import com.vaadin.flow.component.upload.UploadI18N;
import cz.uhk.zlesak.threejslearningapp.i18n.I18nAware;

/**
 * The upload limits, in one place for the browser and for the server. The browser's check only saves
 * the user a pointless transfer; the one that counts is in {@link LimitedUploadHandler}.
 */
public final class UploadLimits {
    /** Largest file: a model, a texture, an area map or a chapter to import. */
    public static final int MAX_FILE_BYTES = 50 * 1024 * 1024;

    /** Largest upload request. A file sent as a form is a little longer than the file itself. */
    public static final long MAX_REQUEST_BYTES = MAX_FILE_BYTES + 1024 * 1024;

    /** Files in a field that takes more than one, such as the further textures of a model. */
    public static final int MAX_FILES_PER_FIELD = 50;

    private UploadLimits() {
    }

    static String fileTooBig(I18nAware texts) {
        return texts.text("upload.error.fileTooBig", MAX_FILE_BYTES / (1024 * 1024));
    }

    static String tooManyFiles(I18nAware texts, int maxFiles) {
        return texts.text("upload.error.tooManyFiles", maxFiles);
    }

    /** What the component itself shows for the limits; everything else keeps Vaadin's own texts. */
    static UploadI18N messages(I18nAware texts, int maxFiles) {
        return new UploadI18N()
                .setError(new UploadI18N.Error()
                        .setFileIsTooBig(fileTooBig(texts))
                        .setTooManyFiles(tooManyFiles(texts, maxFiles)))
                .setUploading(new UploadI18N.Uploading()
                        .setError(new UploadI18N.Uploading.Error()
                                .setFileTooLarge(fileTooBig(texts))
                                .setForbidden(texts.text("upload.error.refused"))));
    }
}
