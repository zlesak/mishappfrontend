package cz.uhk.zlesak.threejslearningapp.backend.persistence;

import cz.uhk.zlesak.threejslearningapp.MishAppFrontendApplication;
import cz.uhk.zlesak.threejslearningapp.backend.service.ChapterBackendService;
import cz.uhk.zlesak.threejslearningapp.backend.service.CurrentUserProvider;
import cz.uhk.zlesak.threejslearningapp.backend.service.FileStorageService;
import cz.uhk.zlesak.threejslearningapp.backend.service.ModelBackendService;
import cz.uhk.zlesak.threejslearningapp.common.logging.AuditLog;
import cz.uhk.zlesak.threejslearningapp.domain.model.FileSenseType;
import cz.uhk.zlesak.threejslearningapp.domain.model.InputFileDesc;
import cz.uhk.zlesak.threejslearningapp.domain.model.ModelEntity;
import cz.uhk.zlesak.threejslearningapp.domain.model.ModelFileEntity;
import cz.uhk.zlesak.threejslearningapp.domain.model.QuickModelEntity;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.data.mongodb.autoconfigure.DataMongoAutoConfiguration;
import org.springframework.boot.mongodb.autoconfigure.MongoAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.mapping.PersistentEntity;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.convert.MappingMongoConverter;
import org.springframework.data.mongodb.core.convert.MongoConverter;
import org.springframework.data.mongodb.core.convert.MongoCustomConversions;
import org.springframework.data.mongodb.core.convert.NoOpDbRefResolver;
import org.springframework.data.mongodb.core.mapping.MongoMappingContext;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Every stored class needs a {@code _class} alias of its own.
 *
 * <p>When two share one, the first read after a start takes whichever Spring Data happens to list
 * first and keeps it until the next restart, and the class written second is then refused. The list
 * is a set ordered by identity hash, so the outcome differs from start to start. The model tests
 * therefore put a chosen class at the front of it, which makes the unlucky start happen every time.
 * No MongoDB is needed.
 */
class StoredTypeAliasTest {

    private static final String MODEL_ID = "model-1";

    private static final String STORED_MODEL = """
            {"_id": "model-1", "_class": "Model", "name": "Lebka", "creatorId": "alice", "creatorName": "Alice",
             "created": {"$date": "2026-11-01T10:00:00.123Z"}, "updated": {"$date": "2026-11-01T10:05:00.456Z"},
             "description": "thumb", "isAdvanced": true,
             "model": {"_id": "file-1", "name": "Lebka", "senseType": "MODEL", "related": [
               {"_id": "tex-1", "name": "main.jpg", "senseType": "MAIN_TEXTURE", "related": []}]},
             "mainTexture": {"_id": "tex-1", "name": "main.jpg", "textureFileId": "tex-1", "modelId": "file-1", "isPrimary": true},
             "otherTextures": []}
            """;

    /** The application's own persistence configuration, with entities scanned from the same package. */
    @Configuration(proxyBeanMethods = false)
    @AutoConfigurationPackage(basePackageClasses = MishAppFrontendApplication.class)
    @ComponentScan(basePackageClasses = MongoCollections.class)
    static class PersistenceOnly {
    }

    private final ApplicationContextRunner freshApplication = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(MongoAutoConfiguration.class, DataMongoAutoConfiguration.class))
            .withUserConfiguration(PersistenceOnly.class);

    /** Covers classes added later too: both annotations are inherited, so a subclass is easily caught out. */
    @Test
    void noTwoStoredClassesShareAnAlias() {
        freshApplication.run(context -> {
            Map<Object, List<String>> classesByAlias = context.getBean(MongoMappingContext.class)
                    .getPersistentEntities().stream()
                    .filter(entity -> entity.getTypeAlias().isPresent())
                    .collect(Collectors.groupingBy(entity -> entity.getTypeAlias().getValue(),
                            Collectors.mapping(PersistentEntity::getName, Collectors.toList())));

            assertThat(classesByAlias).containsKeys("Model", "Chapter", "Quiz", "QuizResult");
            assertThat(classesByAlias.entrySet()).filteredOn(entry -> entry.getValue().size() > 1).isEmpty();
        });
    }

    @ParameterizedTest
    @ValueSource(classes = {ModelEntity.class, QuickModelEntity.class})
    void aStoredModelIsReadAsTheStoredClassAndWrittenBackUnchanged(Class<?> listedFirst) {
        withFreshConverter(listedFirst, converter -> {
            QuickModelEntity model = converter.read(QuickModelEntity.class, Document.parse(STORED_MODEL));
            Document writtenBack = new Document();
            converter.write(model, writtenBack);

            assertThat(model.getClass()).isEqualTo(QuickModelEntity.class);
            assertThat(writtenBack).isEqualTo(Document.parse(STORED_MODEL));
        });
    }

    @ParameterizedTest
    @MethodSource("startsAndOrders")
    void modelsCanBeUploadedEditedAndRenamedInAnyOrderAfterARead(Class<?> listedFirst, List<Save> order) {
        withFreshConverter(listedFirst, converter -> {
            Map<String, Document> stored = new HashMap<>(Map.of(MODEL_ID, Document.parse(STORED_MODEL)));
            ModelBackendService service = serviceOver(stored, converter);
            service.require(MODEL_ID);

            for (Save save : order) {
                switch (save) {
                    case UPLOAD -> service.upload(List.of(), DESCRIPTOR, "", false);
                    case EDIT -> service.update(MODEL_ID, List.of(), DESCRIPTOR, "edited", false,
                            service.require(MODEL_ID).getUpdated());
                    case RENAME -> service.renameKeepingFiles(MODEL_ID, "renamed",
                            service.require(MODEL_ID).getUpdated());
                }
            }

            assertThat(stored).containsOnlyKeys(MODEL_ID, "uploaded");
            assertThat(stored.values()).extracting(document -> document.get("_class")).containsOnly("Model");
            assertThat(service.require(MODEL_ID).getDescription()).isEqualTo("edited");
            assertThat(service.require(MODEL_ID).getName())
                    .isEqualTo(order.indexOf(Save.RENAME) > order.indexOf(Save.EDIT) ? "renamed" : "new.glb");
        });
    }

    private enum Save { UPLOAD, EDIT, RENAME }

    private static final InputFileDesc DESCRIPTOR =
            new InputFileDesc("new.glb", "new.glb", "", FileSenseType.MODEL, List.of(), null);

    static Stream<Arguments> startsAndOrders() {
        return Stream.of(ModelEntity.class, QuickModelEntity.class).flatMap(listedFirst -> Stream.of(
                        List.of(Save.UPLOAD, Save.EDIT, Save.RENAME), List.of(Save.UPLOAD, Save.RENAME, Save.EDIT),
                        List.of(Save.EDIT, Save.UPLOAD, Save.RENAME), List.of(Save.EDIT, Save.RENAME, Save.UPLOAD),
                        List.of(Save.RENAME, Save.UPLOAD, Save.EDIT), List.of(Save.RENAME, Save.EDIT, Save.UPLOAD))
                .map(order -> Arguments.of(listedFirst, order)));
    }

    /** A converter as after a fresh start in which Spring Data lists the given class before all others. */
    private void withFreshConverter(Class<?> listedFirst, Consumer<MongoConverter> check) {
        freshApplication.run(context -> check.accept(converterListingFirst(listedFirst, context)));
    }

    private static MongoConverter converterListingFirst(Class<?> listedFirst, ApplicationContext context) {
        MongoMappingContext types = Mockito.spy(context.getBean(MongoMappingContext.class));
        Mockito.doAnswer(call -> {
            List<PersistentEntity<?, ?>> entities = new ArrayList<>((Collection<PersistentEntity<?, ?>>) call.callRealMethod());
            assertThat(entities).extracting(PersistentEntity::getType).contains((Class) listedFirst);
            entities.sort(Comparator.comparing(entity -> entity.getType() != listedFirst));
            return entities;
        }).when(types).getPersistentEntities();

        MappingMongoConverter converter = new MappingMongoConverter(NoOpDbRefResolver.INSTANCE, types);
        converter.setCustomConversions(context.getBean(MongoCustomConversions.class));
        converter.afterPropertiesSet();

        // The first read of a stored model, which settles the class for good. If Spring Data ever stops
        // consulting the list for it, the order above forces nothing and these tests would prove nothing.
        Mockito.clearInvocations(types);
        converter.getTypeMapper().readType(new Document("_class", "Model"));
        Mockito.verify(types, Mockito.atLeastOnce().description(
                "Resolving an alias no longer asks for the listed classes, so the unlucky start is not forced"))
                .getPersistentEntities();
        return converter;
    }

    /** The real service over documents that only the given converter reads and writes. */
    @SuppressWarnings("unchecked")
    private static ModelBackendService serviceOver(Map<String, Document> stored, MongoConverter converter) {
        ModelRepository repository = Mockito.mock(ModelRepository.class);
        Mockito.when(repository.findById(Mockito.anyString())).thenAnswer(call ->
                Optional.ofNullable(stored.get(call.<String>getArgument(0)))
                        .map(document -> converter.read(QuickModelEntity.class, document)));
        Mockito.when(repository.save(Mockito.any())).thenAnswer(call -> {
            QuickModelEntity model = call.getArgument(0);
            model.setId("uploaded");
            write(model, stored, converter);
            return model;
        });
        MongoTemplate template = Mockito.mock(MongoTemplate.class);
        Mockito.when(template.findAndReplace(Mockito.any(), Mockito.any(), Mockito.any(),
                Mockito.eq(QuickModelEntity.class), Mockito.eq(MongoCollections.MODEL))).thenAnswer(call -> {
            QuickModelEntity model = call.getArgument(1);
            Document replaced = stored.get(model.getId());
            write(model, stored, converter);
            return converter.read(QuickModelEntity.class, replaced);
        });
        FileStorageService files = Mockito.mock(FileStorageService.class);
        Mockito.when(files.store(Mockito.anyMap(), Mockito.any())).thenAnswer(call -> ModelFileEntity.builder()
                .id("new-file").name("new.glb").senseType(FileSenseType.MODEL).related(List.of()).build());
        CurrentUserProvider user = Mockito.mock(CurrentUserProvider.class);
        Mockito.when(user.requireUserId()).thenReturn("alice");

        return new ModelBackendService(repository, files, Mockito.mock(ListingQueries.class), user,
                Mockito.mock(AuditLog.class), new VersionedWrites(template),
                (ObjectProvider<ChapterBackendService>) Mockito.mock(ObjectProvider.class));
    }

    private static void write(QuickModelEntity model, Map<String, Document> stored, MongoConverter converter) {
        Document document = new Document();
        converter.write(model, document);
        stored.put(model.getId(), document);
    }
}
