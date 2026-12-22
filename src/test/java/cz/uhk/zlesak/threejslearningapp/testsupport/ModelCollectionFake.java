package cz.uhk.zlesak.threejslearningapp.testsupport;

import cz.uhk.zlesak.threejslearningapp.domain.model.QuickModelEntity;
import org.bson.Document;
import org.mockito.Mockito;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.convert.MongoConverter;
import org.springframework.data.mongodb.core.convert.QueryMapper;
import org.springframework.data.mongodb.core.query.Query;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;

/**
 * Model collection behind a spied {@link MongoTemplate}. Models are kept in the form the real
 * converter writes, and {@code exists} evaluates the query the real mapper produces, so a query that
 * looks at the wrong path or compares a string with an ObjectId finds nothing here either.
 *
 * <p>Understands only {@code $or} and equality on (nested) fields; anything else fails loudly.
 */
public class ModelCollectionFake {

    private final List<Document> stored = new ArrayList<>();
    private final MongoConverter converter;

    /**
     * @param spiedTemplate Mockito spy of the application's template.
     */
    public ModelCollectionFake(MongoTemplate spiedTemplate) {
        converter = spiedTemplate.getConverter();
        Mockito.doAnswer(call -> exists(call.getArgument(0)))
                .when(spiedTemplate).exists(Mockito.any(Query.class), Mockito.eq(QuickModelEntity.class));
    }

    /**
     * @param model model to store.
     */
    public void put(QuickModelEntity model) {
        Document document = new Document();
        converter.write(model, document);
        stored.add(document);
    }

    private boolean exists(Query query) {
        Document mapped = new QueryMapper(converter).getMappedObject(query.getQueryObject(),
                converter.getMappingContext().getPersistentEntity(QuickModelEntity.class));
        return stored.stream().anyMatch(document -> matches(document, mapped));
    }

    private static boolean matches(Document document, Document criteria) {
        return criteria.entrySet().stream().allMatch(entry -> {
            if (entry.getKey().equals("$or")) {
                return ((Collection<?>) entry.getValue()).stream()
                        .anyMatch(clause -> matches(document, (Document) clause));
            }
            if (entry.getKey().startsWith("$") || entry.getValue() instanceof Document) {
                throw new UnsupportedOperationException("Query not understood by the fake: " + criteria.toJson());
            }
            return valuesAt(document, Arrays.asList(entry.getKey().split("\\."))).contains(entry.getValue());
        });
    }

    /** Follows a dotted path the way Mongo does, stepping into every element of an array. */
    private static List<Object> valuesAt(Object node, List<String> path) {
        if (node instanceof Collection<?> elements) {
            return elements.stream().flatMap(element -> valuesAt(element, path).stream()).toList();
        }
        if (path.isEmpty()) {
            return node == null ? List.of() : List.of(node);
        }
        return node instanceof Document document
                ? valuesAt(document.get(path.getFirst()), path.subList(1, path.size()))
                : List.of();
    }
}
