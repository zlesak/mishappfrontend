package cz.uhk.zlesak.threejslearningapp.components.inputs.files;

import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.html.Span;
import com.vaadin.flow.component.orderedlayout.HorizontalLayout;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.shared.Tooltip;
import com.vaadin.flow.component.textfield.TextField;
import com.vaadin.flow.component.upload.Upload;
import cz.uhk.zlesak.threejslearningapp.common.InputStreamMultipartFile;
import cz.uhk.zlesak.threejslearningapp.components.notifications.ErrorNotification;
import cz.uhk.zlesak.threejslearningapp.i18n.I18nAware;
import lombok.Getter;
import lombok.Setter;
import org.springframework.context.annotation.Scope;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;

/**
 * Custom upload component that allows multiple file uploads with a memory buffer.
 * It provides listeners for file upload success, removal, and rejection.
 * It also supports setting accepted file types. The size and number of files are in {@link UploadLimits}.
 */
@Getter
@Scope("prototype")
public class FileUpload extends Upload implements I18nAware {
    private final VerticalLayout fileListLayout = new VerticalLayout();
    @Getter
    private final List<InputStreamMultipartFile> uploadedFiles = new ArrayList<>();
    @Setter
    private BiConsumer<String, InputStreamMultipartFile> uploadListener;
    private final boolean canNameFiles;
    private final int fileLimit;

    /**
     * Constructor for UploadComponent.
     *
     * @param acceptedFileTypes List of accepted file types for upload.
     * @param maxOneFile        If true, restricts the upload to a maximum of one file.
     * @param canNameFiles      If true, display names can be entered by the user for individual files.
     */
    public FileUpload(List<String> acceptedFileTypes, boolean maxOneFile, boolean canNameFiles) {
        this(acceptedFileTypes, maxOneFile, canNameFiles, true);
    }

    /**
     * Constructs the upload component with drag-and-drop support controlled by a flag.
     *
     * @param acceptedFileTypes  list of accepted file extensions or MIME types
     * @param maxOneFile         if {@code true}, restricts the upload to one file at a time
     * @param canNameFiles       if {@code true}, shows a display-name field for each uploaded file
     * @param dragAndDropEnabled if {@code true}, enables the drag-and-drop drop zone
     */
    public FileUpload(List<String> acceptedFileTypes, boolean maxOneFile, boolean canNameFiles, boolean dragAndDropEnabled) {
        super();
        this.canNameFiles = canNameFiles;
        this.fileLimit = maxOneFile ? 1 : UploadLimits.MAX_FILES_PER_FIELD;
        setUploadHandler(new LimitedUploadHandler(this,
                () -> hasRoomForFile() ? null : UploadLimits.tooManyFiles(this, fileLimit),
                (metadata, data) -> {
                    // Several uploads may have started while there was still room.
                    if (!hasRoomForFile()) {
                        new ErrorNotification(UploadLimits.tooManyFiles(this, fileLimit));
                        return;
                    }
                    String fileName = metadata.fileName();
                    InputStreamMultipartFile uploadedMultipartFile;
                    uploadedMultipartFile = new InputStreamMultipartFile(new ByteArrayInputStream(data), fileName, null);

                    uploadedFiles.add(uploadedMultipartFile);
                    if (uploadListener != null) {
                        uploadListener.accept(fileName, uploadedMultipartFile);
                    }
                    if (canNameFiles) {
                        HorizontalLayout fileRow = getHorizontalLayout(fileName, uploadedMultipartFile);
                        fileListLayout.add(fileRow);
                    }
                }));
        setMaxFiles(fileLimit);
        setMaxFileSize(UploadLimits.MAX_FILE_BYTES);
        setI18n(UploadLimits.messages(this, fileLimit));
        setAcceptedFileTypes(acceptedFileTypes);
        if (dragAndDropEnabled) {
            setDropLabel(new Span(text("upload.dropLabel.information")));
        } else {
            setDropAllowed(false);
            setDropLabel(null);
        }

        fileListLayout.setPadding(false);
        fileListLayout.setSpacing(true);
        fileListLayout.setWidthFull();

        getElement().appendChild(fileListLayout.getElement());

        addFileRemovedListener(event -> {
            String fileName = event.getFileName();
            uploadedFiles.removeIf(f -> f.getName().equals(fileName));
            fileListLayout.getChildren()
                    .filter(c -> c.getId().isPresent() && c.getId().get().equals("file-row-" + fileName.hashCode()))
                    .findFirst()
                    .ifPresent(fileListLayout::remove);
        });

        addFileRejectedListener(event -> {
            String errorMessage = event.getErrorMessage();
            new ErrorNotification(errorMessage);
        });

        String toolTipText = text("upload.file.format.info.multiple") + ": " + String.join(", ", acceptedFileTypes);

        if (maxOneFile) {
            toolTipText = text("upload.file.format.info.single") + ": " + String.join(", ", acceptedFileTypes);
        }

        Tooltip.forComponent(this)
                .withText(toolTipText)
                .withPosition(Tooltip.TooltipPosition.TOP_START);
        setUploadButton(new Button(text("upload.file") + " (" + String.join(", ", acceptedFileTypes) + ")"));
    }

    /**
     * Creates a horizontal layout for displaying the file name and a text field for the display name.
     * The text field allows the user to change the display name of the file.
     *
     * @param fileName the name of the file to be displayed
     * @param file     the InputStreamMultipartFile object containing the file data
     * @return a HorizontalLayout containing the file name and display name text field
     */
    HorizontalLayout getHorizontalLayout(String fileName, InputStreamMultipartFile file) {
        TextField displayNameField = new TextField(text("upload.horizontalLayout.file.displayName"));
        displayNameField.setValue(file.getDisplayName());
        displayNameField.addValueChangeListener(e -> file.setDisplayName(e.getValue()));
        displayNameField.setWidthFull();
        Span fileNameLabel = new Span(fileName);
        HorizontalLayout fileRow = new HorizontalLayout(fileNameLabel, displayNameField);
        fileRow.setAlignItems(HorizontalLayout.Alignment.CENTER);
        fileRow.setId("file-row-" + fileName.hashCode());
        fileRow.setWidthFull();
        return fileRow;
    }

    /**
     * Pre-fills the component with saved files related to current edited model entity.
     * This is used when editing an existing model entity, where the files are already stored in the backend and need to be displayed in the upload component.
     * The method adds the provided file to the list of uploaded files and updates the UI to reflect the pre-filled file, including triggering the upload listener and adding a row for the file if naming is enabled.
     *
     * @param file the pre-downloaded file to inject
     */
    public void addPrefilledFile(InputStreamMultipartFile file) {
        acceptFile(file);
    }

    /**
     * Takes in a file this component did not receive itself — one already stored in the backend, or one
     * the combined drop zone sorted into this section — and treats it exactly as an upload.
     *
     * @param file the file to take over
     */
    public void acceptFile(InputStreamMultipartFile file) {
        uploadedFiles.add(file);

        if (uploadListener != null) {
            uploadListener.accept(file.getOriginalFilename(), file);
        }

        if (canNameFiles) {
            HorizontalLayout fileRow = getHorizontalLayout(file.getOriginalFilename(), file);
            fileListLayout.add(fileRow);
        }

        getElement().executeJs("""
                    const file = {
                        name: $0,
                        progress: 100,
                        complete: true,
                        error: false
                    };
                    this.files = this.files || [];
                    this.files.push(file);
                    this.requestContentUpdate();
                """, file.getOriginalFilename());
    }

    /**
     * @return whether another file fits into this field
     */
    public boolean hasRoomForFile() {
        return uploadedFiles.size() < fileLimit;
    }

    /**
     * Clears the list of uploaded files and input streams that it has saved in operation.
     */
    public void clear() {
        uploadedFiles.clear();
    }

    /**
     * Sets the accepted file types for the upload component.
     *
     * @param acceptedFileTypes Array of accepted file types.
     */
    public void setAcceptedFileTypes(List<String> acceptedFileTypes) {
        setAcceptedFileTypes(acceptedFileTypes.toArray(new String[0]));
        Button uploadButton = (Button) getUploadButton();
        uploadButton.setText(text("upload.file") + " (" + String.join(", ", acceptedFileTypes) + ")");
    }
}
