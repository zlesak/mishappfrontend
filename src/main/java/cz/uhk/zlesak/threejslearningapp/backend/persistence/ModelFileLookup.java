package cz.uhk.zlesak.threejslearningapp.backend.persistence;

import cz.uhk.zlesak.threejslearningapp.domain.model.ModelFileEntity;
import cz.uhk.zlesak.threejslearningapp.domain.model.QuickModelEntity;
import lombok.RequiredArgsConstructor;
import org.bson.types.ObjectId;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.stream.IntStream;

/**
 * Answers which stored files belong to a model.
 *
 * <p>The file tree is nested inside the model document and Mongo has no "at any depth" operator, so
 * the lookup names the path of every level an upload may have. Each of those paths is indexed on
 * {@link QuickModelEntity}: a page loads several files, and a single level without an index would
 * turn the whole {@code $or} into a scan of all models.
 */
@Component
@RequiredArgsConstructor
public class ModelFileLookup {

    /** Path of the file id at each level of the tree, the model file itself first. */
    static final List<String> FILE_ID_PATHS = IntStream.rangeClosed(0, ModelFileEntity.MAX_DEPTH)
            .mapToObj(depth -> "model." + "related.".repeat(depth) + "_id")
            .toList();

    private final MongoTemplate mongoTemplate;

    /**
     * @param fileId GridFS id.
     * @return whether the file is part of the file tree of some stored model.
     */
    public boolean belongsToAModel(String fileId) {
        if (!ObjectId.isValid(fileId)) {
            return false;
        }
        // The mapping stores a nested id as an ObjectId, not as the string the entity carries.
        ObjectId storedId = new ObjectId(fileId);
        Criteria anyLevel = new Criteria().orOperator(FILE_ID_PATHS.stream()
                .map(path -> Criteria.where(path).is(storedId))
                .toList());
        return mongoTemplate.exists(new Query(anyLevel), QuickModelEntity.class);
    }
}
