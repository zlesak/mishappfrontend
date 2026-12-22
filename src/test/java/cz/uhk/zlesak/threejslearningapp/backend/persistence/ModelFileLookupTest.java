package cz.uhk.zlesak.threejslearningapp.backend.persistence;

import com.mongodb.client.MongoClient;
import cz.uhk.zlesak.threejslearningapp.domain.model.ModelFileEntity;
import cz.uhk.zlesak.threejslearningapp.domain.model.QuickModelEntity;
import cz.uhk.zlesak.threejslearningapp.testsupport.ModelCollectionFake;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.MongoPersistentEntityIndexResolver;
import org.springframework.data.mongodb.core.mapping.MongoMappingContext;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;

class ModelFileLookupTest {

    private final MongoTemplate mongoTemplate =
            Mockito.spy(new MongoTemplate(Mockito.mock(MongoClient.class), "mish-test"));
    private final ModelCollectionFake models = new ModelCollectionFake(mongoTemplate);
    private final ModelFileLookup lookup = new ModelFileLookup(mongoTemplate);

    @Test
    void findsAFileAtEveryLevelAnUploadMayHave() {
        models.put(QuickModelEntity.builder().id("6a6b821c95b2ddc6bb4aa700").model(chain(0)).build());

        for (int depth = 0; depth <= ModelFileEntity.MAX_DEPTH; depth++) {
            assertThat(lookup.belongsToAModel(idAt(depth))).as("file at level %d", depth).isTrue();
        }
        assertThat(lookup.belongsToAModel("6a6b821c95b2ddc6bb4aa8ff")).isFalse();
    }

    @Test
    void doesNotTakeTheIdOfTheModelItselfForAFile() {
        models.put(QuickModelEntity.builder().id("6a6b821c95b2ddc6bb4aa700").model(chain(0)).build());

        assertThat(lookup.belongsToAModel("6a6b821c95b2ddc6bb4aa700")).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "abc", "main"})
    void anIdThatCannotBeAStoredFileBelongsToNothing(String fileId) {
        assertThat(lookup.belongsToAModel(fileId)).isFalse();
        Mockito.verify(mongoTemplate, Mockito.never()).exists(Mockito.any(), Mockito.eq(QuickModelEntity.class));
    }

    @Test
    void everyLevelIsIndexed() {
        // Mongo answers an $or from indexes only when every branch has one.
        List<String> indexed = StreamSupport.stream(new MongoPersistentEntityIndexResolver(
                        (MongoMappingContext) mongoTemplate.getConverter().getMappingContext())
                        .resolveIndexFor(QuickModelEntity.class).spliterator(), false)
                .flatMap(index -> index.getIndexKeys().keySet().stream())
                .toList();

        assertThat(indexed).containsAll(ModelFileLookup.FILE_ID_PATHS);
    }

    private static ModelFileEntity chain(int depth) {
        List<ModelFileEntity> related = new ArrayList<>();
        if (depth < ModelFileEntity.MAX_DEPTH) {
            related.add(chain(depth + 1));
        }
        return ModelFileEntity.builder().id(idAt(depth)).related(related).build();
    }

    private static String idAt(int depth) {
        return "6a6b821c95b2ddc6bb4aa80" + depth;
    }
}
