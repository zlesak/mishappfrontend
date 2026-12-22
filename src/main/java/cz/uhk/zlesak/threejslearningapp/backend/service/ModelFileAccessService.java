package cz.uhk.zlesak.threejslearningapp.backend.service;

import cz.uhk.zlesak.threejslearningapp.backend.BackendException;
import cz.uhk.zlesak.threejslearningapp.backend.persistence.ModelFileLookup;
import cz.uhk.zlesak.threejslearningapp.common.logging.AuditLog;
import lombok.RequiredArgsConstructor;
import org.springframework.data.mongodb.gridfs.GridFsResource;
import org.springframework.stereotype.Service;

/**
 * Decides which stored files a user may read, for the browser's downloads and the UI's alike.
 *
 * <p>Every signed-in user may view every model, so a file may be read exactly when it is part of
 * one. Knowing the id of anything else in GridFS is not enough. Should models ever stop being
 * visible to everybody, this is the place for that rule.
 */
@Service
@RequiredArgsConstructor
public class ModelFileAccessService {

    private final ModelFileLookup modelFileLookup;
    private final FileStorageService fileStorageService;
    private final AuditLog auditLog;

    /**
     * @param fileId id of the file.
     * @return the stored file.
     * @throws BackendException.NotFound when there is no such file, and equally when it exists but
     *                                   may not be read: a different answer would confirm that a
     *                                   guessed id is real.
     */
    public GridFsResource requireReadable(String fileId) {
        if (!modelFileLookup.belongsToAModel(fileId)) {
            if (fileStorageService.exists(fileId)) {
                auditLog.denied(AuditLog.Action.DOWNLOAD, "file", fileId, "not part of any model");
            }
            throw FileStorageService.notFound(fileId);
        }
        return fileStorageService.requireResource(fileId);
    }
}
