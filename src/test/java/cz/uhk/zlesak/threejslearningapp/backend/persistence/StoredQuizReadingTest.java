package cz.uhk.zlesak.threejslearningapp.backend.persistence;

import cz.uhk.zlesak.threejslearningapp.MishAppFrontendApplication;
import cz.uhk.zlesak.threejslearningapp.domain.chapter.ChapterEntity;
import cz.uhk.zlesak.threejslearningapp.domain.model.ModelEntity;
import cz.uhk.zlesak.threejslearningapp.domain.model.QuickModelEntity;
import cz.uhk.zlesak.threejslearningapp.domain.quiz.QuestionTypeEnum;
import cz.uhk.zlesak.threejslearningapp.domain.quiz.QuizEntity;
import cz.uhk.zlesak.threejslearningapp.domain.quiz.QuizValidationQuestion;
import cz.uhk.zlesak.threejslearningapp.domain.quiz.QuizValidationResult;
import cz.uhk.zlesak.threejslearningapp.domain.quiz.answer.*;
import cz.uhk.zlesak.threejslearningapp.domain.quiz.question.*;
import cz.uhk.zlesak.threejslearningapp.domain.quiz.submission.*;
import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.data.mongodb.autoconfigure.DataMongoAutoConfiguration;
import org.springframework.boot.mongodb.autoconfigure.MongoAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.type.filter.AssignableTypeFilter;
import org.springframework.data.mapping.PersistentEntity;
import org.springframework.data.mongodb.core.convert.MongoConverter;
import org.springframework.data.mongodb.core.mapping.MongoMappingContext;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Reads stored quizzes the way a freshly started application does: before it has written any.
 *
 * <p>Every test gets its own mapping context and converter. A shared one would hide the problem, as
 * writing a type once is enough for the context to know its alias from then on. The documents are
 * spelled out rather than produced by the converter for the same reason, and because they are the
 * format already sitting in the database. No MongoDB is needed.
 */
class StoredQuizReadingTest {

    private static final String STORED_QUIZ = """
            {"_id": "quiz-1", "_class": "Quiz", "name": "Mozek", "chapterId": "chapter-1", "timeLimit": 10,
             "questions": [
              {"_class": "SingleChoiceQuestionData", "questionId": "q1", "type": "SINGLE_CHOICE", "points": 1, "options": ["a", "b"]},
              {"_class": "MultipleChoiceQuestionData", "questionId": "q2", "type": "MULTIPLE_CHOICE", "points": 2, "options": ["a", "b", "c"]},
              {"_class": "OpenTextQuestionData", "questionId": "q3", "type": "OPEN_TEXT", "points": 3, "placeholder": "..."},
              {"_class": "MatchingQuestionData", "questionId": "q4", "type": "MATCHING", "points": 4, "leftItems": ["l0", "l1"], "rightItems": ["r0", "r1"]},
              {"_class": "OrderingQuestionData", "questionId": "q5", "type": "ORDERING", "points": 5, "items": ["x", "y"]},
              {"_class": "TextureClickQuestionData", "questionId": "q6", "type": "TEXTURE_CLICK", "points": 6, "modelId": "m1", "textureId": "t1"}],
             "answers": [
              {"_class": "SingleChoiceAnswerData", "questionId": "q1", "type": "SINGLE_CHOICE", "correctIndex": 1},
              {"_class": "MultipleChoiceAnswerData", "questionId": "q2", "type": "MULTIPLE_CHOICE", "correctItems": [0, 2]},
              {"_class": "OpenTextAnswerData", "questionId": "q3", "type": "OPEN_TEXT", "acceptableAnswers": ["ano"], "exactMatch": true},
              {"_class": "MatchingAnswerData", "questionId": "q4", "type": "MATCHING", "correctMatches": {"0": 1, "1": 0}},
              {"_class": "OrderingAnswerData", "questionId": "q5", "type": "ORDERING", "correctOrder": [1, 0]},
              {"_class": "TextureClickAnswerData", "questionId": "q6", "type": "TEXTURE_CLICK", "modelId": "m1", "textureId": "t1", "hexColor": "#ff0000"}]}
            """;

    private static final String STORED_RESULT = """
            {"_id": "result-1", "_class": "QuizResult", "quizId": "quiz-1", "userId": "bart", "maxScore": 21,
             "questionResults": [
              {"questionText": "1", "isCorrect": true, "points": 1, "submission":
                {"_class": "SingleChoiceSubmissionData", "questionId": "q1", "type": "SINGLE_CHOICE", "selectedIndex": 1}},
              {"questionText": "2", "isCorrect": true, "points": 2, "submission":
                {"_class": "MultipleChoiceSubmissionData", "questionId": "q2", "type": "MULTIPLE_CHOICE", "selectedItems": [0, 2]}},
              {"questionText": "3", "isCorrect": true, "points": 3, "submission":
                {"_class": "OpenTextSubmissionData", "questionId": "q3", "type": "OPEN_TEXT", "text": "ano"}},
              {"questionText": "4", "isCorrect": true, "points": 4, "submission":
                {"_class": "MatchingSubmissionData", "questionId": "q4", "type": "MATCHING", "matches": {"0": 1, "1": 0}}},
              {"questionText": "5", "isCorrect": true, "points": 5, "submission":
                {"_class": "OrderingSubmissionData", "questionId": "q5", "type": "ORDERING", "order": [1, 0]}},
              {"questionText": "6", "isCorrect": true, "points": 6, "submission":
                {"_class": "TextureClickSubmissionData", "questionId": "q6", "type": "TEXTURE_CLICK", "modelId": "m1", "textureId": "t1", "hexColor": "#ff0000"}}]}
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

    @Test
    void readsAStoredQuizWithEveryQuestionTypeBeforeAnythingWasWritten() {
        withFreshConverter(converter -> {
            QuizEntity quiz = converter.read(QuizEntity.class, Document.parse(STORED_QUIZ));

            assertThat(quiz).isEqualTo(quiz());
        });
    }

    @Test
    void readsAStoredResultWithEverySubmissionTypeBeforeAnythingWasWritten() {
        withFreshConverter(converter -> {
            QuizValidationResult result = converter.read(QuizValidationResult.class, Document.parse(STORED_RESULT));

            assertThat(result).isEqualTo(result());
        });
    }

    @Test
    void writesQuizzesAndResultsInTheFormatAlreadyStored() {
        withFreshConverter(converter -> {
            Document quiz = new Document();
            converter.write(quiz(), quiz);
            Document result = new Document();
            converter.write(result(), result);

            assertThat(quiz).isEqualTo(Document.parse(STORED_QUIZ));
            assertThat(result).isEqualTo(Document.parse(STORED_RESULT));
        });
    }

    /** Makes a new question type fail here until its stored form is among the documents read above. */
    @Test
    void coversEveryQuestionAnswerAndSubmissionClass() {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        Stream.of(AbstractQuestionData.class, AbstractAnswerData.class, AbstractSubmissionData.class)
                .map(AssignableTypeFilter::new)
                .forEach(scanner::addIncludeFilter);
        List<String> existing = scanner.findCandidateComponents(MishAppFrontendApplication.class.getPackageName())
                .stream().map(BeanDefinition::getBeanClassName).toList();

        List<String> covered = Stream.of(quiz().getQuestions().stream(), quiz().getAnswers().stream(),
                        result().getQuestionResults().stream().map(QuizValidationQuestion::getSubmission))
                .flatMap(stream -> stream)
                .map(part -> part.getClass().getName())
                .toList();

        assertThat(covered).containsExactlyInAnyOrderElementsOf(existing);
    }

    /** Indexes are created at start-up for exactly these classes, so none may drop out or be added. */
    @Test
    void stillKnowsEveryDocumentClassFromTheStart() {
        freshApplication.run(context -> assertThat(context.getBean(MongoMappingContext.class).getPersistentEntities()
                .stream()
                .filter(entity -> entity.isAnnotationPresent(
                        org.springframework.data.mongodb.core.mapping.Document.class))
                .map(PersistentEntity::getType)
                .collect(Collectors.<Class<?>>toSet()))
                .containsExactlyInAnyOrder(QuizEntity.class, QuizValidationResult.class, ChapterEntity.class,
                        QuickModelEntity.class, ModelEntity.class, FullTextDocument.class, QuizAttemptDocument.class));
    }

    private void withFreshConverter(Consumer<MongoConverter> check) {
        freshApplication.run(context -> check.accept(context.getBean(MongoConverter.class)));
    }

    private static QuizEntity quiz() {
        return QuizEntity.builder().id("quiz-1").name("Mozek").chapterId("chapter-1").timeLimit(10)
                .questions(List.of(
                        SingleChoiceQuestionData.builder().questionId("q1").type(QuestionTypeEnum.SINGLE_CHOICE)
                                .points(1).options(List.of("a", "b")).build(),
                        MultipleChoiceQuestionData.builder().questionId("q2").type(QuestionTypeEnum.MULTIPLE_CHOICE)
                                .points(2).options(List.of("a", "b", "c")).build(),
                        OpenTextQuestionData.builder().questionId("q3").type(QuestionTypeEnum.OPEN_TEXT)
                                .points(3).placeholder("...").build(),
                        MatchingQuestionData.builder().questionId("q4").type(QuestionTypeEnum.MATCHING)
                                .points(4).leftItems(List.of("l0", "l1")).rightItems(List.of("r0", "r1")).build(),
                        OrderingQuestionData.builder().questionId("q5").type(QuestionTypeEnum.ORDERING)
                                .points(5).items(List.of("x", "y")).build(),
                        TextureClickQuestionData.builder().questionId("q6").type(QuestionTypeEnum.TEXTURE_CLICK)
                                .points(6).modelId("m1").textureId("t1").build()))
                .answers(List.of(
                        SingleChoiceAnswerData.builder().questionId("q1").type(QuestionTypeEnum.SINGLE_CHOICE)
                                .correctIndex(1).build(),
                        MultipleChoiceAnswerData.builder().questionId("q2").type(QuestionTypeEnum.MULTIPLE_CHOICE)
                                .correctItems(List.of(0, 2)).build(),
                        OpenTextAnswerData.builder().questionId("q3").type(QuestionTypeEnum.OPEN_TEXT)
                                .acceptableAnswers(List.of("ano")).exactMatch(true).build(),
                        MatchingAnswerData.builder().questionId("q4").type(QuestionTypeEnum.MATCHING)
                                .correctMatches(Map.of(0, 1, 1, 0)).build(),
                        OrderingAnswerData.builder().questionId("q5").type(QuestionTypeEnum.ORDERING)
                                .correctOrder(List.of(1, 0)).build(),
                        TextureClickAnswerData.builder().questionId("q6").type(QuestionTypeEnum.TEXTURE_CLICK)
                                .modelId("m1").textureId("t1").hexColor("#ff0000").build()))
                .build();
    }

    private static QuizValidationResult result() {
        return QuizValidationResult.builder().id("result-1").quizId("quiz-1").userId("bart").maxScore(21)
                .questionResults(List.of(
                        new QuizValidationQuestion("1", true, 1, SingleChoiceSubmissionData.builder()
                                .questionId("q1").type(QuestionTypeEnum.SINGLE_CHOICE).selectedIndex(1).build()),
                        new QuizValidationQuestion("2", true, 2, MultipleChoiceSubmissionData.builder()
                                .questionId("q2").type(QuestionTypeEnum.MULTIPLE_CHOICE)
                                .selectedItems(List.of(0, 2)).build()),
                        new QuizValidationQuestion("3", true, 3, OpenTextSubmissionData.builder()
                                .questionId("q3").type(QuestionTypeEnum.OPEN_TEXT).text("ano").build()),
                        new QuizValidationQuestion("4", true, 4, MatchingSubmissionData.builder()
                                .questionId("q4").type(QuestionTypeEnum.MATCHING).matches(Map.of(0, 1, 1, 0)).build()),
                        new QuizValidationQuestion("5", true, 5, OrderingSubmissionData.builder()
                                .questionId("q5").type(QuestionTypeEnum.ORDERING).order(List.of(1, 0)).build()),
                        new QuizValidationQuestion("6", true, 6, TextureClickSubmissionData.builder()
                                .questionId("q6").type(QuestionTypeEnum.TEXTURE_CLICK)
                                .modelId("m1").textureId("t1").hexColor("#ff0000").build())))
                .build();
    }
}
