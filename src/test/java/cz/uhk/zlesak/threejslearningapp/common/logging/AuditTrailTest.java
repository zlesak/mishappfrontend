package cz.uhk.zlesak.threejslearningapp.common.logging;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.mongodb.client.result.UpdateResult;
import cz.uhk.zlesak.threejslearningapp.backend.BackendException;
import cz.uhk.zlesak.threejslearningapp.backend.persistence.ChapterRepository;
import cz.uhk.zlesak.threejslearningapp.backend.persistence.ModelRepository;
import cz.uhk.zlesak.threejslearningapp.backend.persistence.QuizRepository;
import cz.uhk.zlesak.threejslearningapp.backend.persistence.QuizResultRepository;
import cz.uhk.zlesak.threejslearningapp.backend.persistence.VersionedWrites;
import cz.uhk.zlesak.threejslearningapp.backend.service.ChapterBackendService;
import cz.uhk.zlesak.threejslearningapp.backend.service.FileStorageService;
import cz.uhk.zlesak.threejslearningapp.backend.service.FullTextSearchService;
import cz.uhk.zlesak.threejslearningapp.backend.service.ModelBackendService;
import cz.uhk.zlesak.threejslearningapp.backend.service.QuizAttemptService;
import cz.uhk.zlesak.threejslearningapp.backend.service.QuizAuthoringValidator;
import cz.uhk.zlesak.threejslearningapp.backend.service.QuizBackendService;
import cz.uhk.zlesak.threejslearningapp.backend.service.QuizGradingService;
import cz.uhk.zlesak.threejslearningapp.backend.service.QuizResultBackendService;
import cz.uhk.zlesak.threejslearningapp.domain.chapter.ChapterEntity;
import cz.uhk.zlesak.threejslearningapp.domain.model.FileSenseType;
import cz.uhk.zlesak.threejslearningapp.domain.model.InputFileDesc;
import cz.uhk.zlesak.threejslearningapp.domain.model.ModelFileEntity;
import cz.uhk.zlesak.threejslearningapp.domain.model.QuickModelEntity;
import cz.uhk.zlesak.threejslearningapp.domain.quiz.QuizEntity;
import cz.uhk.zlesak.threejslearningapp.domain.quiz.QuizSubmissionRequest;
import cz.uhk.zlesak.threejslearningapp.domain.quiz.QuizValidationResult;
import cz.uhk.zlesak.threejslearningapp.testsupport.OAuthTestConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.slf4j.LoggerFactory;
import org.slf4j.event.KeyValuePair;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.logging.logback.StructuredLogEncoder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

/**
 * What the audit trail says about attempts that did not succeed. Runs against the application's own
 * context because a {@code @PreAuthorize} refusal happens in the proxy, before any service code, and
 * reads the lines from the {@code mish.audit} logger because that is what an operator gets.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@ActiveProfiles("test")
@Import(OAuthTestConfig.class)
class AuditTrailTest {

    private static final Instant STORED = Instant.parse("2026-01-01T00:00:00Z");
    private static final String[] AUTHORING = {"ROLE_CREATE_CHAPTER", "ROLE_CREATE_QUIZ"};

    @Autowired
    private ChapterBackendService chapters;
    @Autowired
    private QuizBackendService quizzes;
    @Autowired
    private ModelBackendService models;
    @Autowired
    private QuizResultBackendService results;

    @MockitoBean
    private ChapterRepository chapterRepository;
    @MockitoBean
    private QuizRepository quizRepository;
    @MockitoBean
    private ModelRepository modelRepository;
    @MockitoBean
    private QuizResultRepository quizResultRepository;
    /** A spy, because the auto-configured GridFS template needs the real converter. */
    @MockitoSpyBean
    private MongoTemplate mongoTemplate;
    @MockitoBean
    private VersionedWrites versionedWrites;
    @MockitoBean
    private FileStorageService fileStorageService;
    @MockitoBean
    private FullTextSearchService fullTextSearchService;
    @MockitoBean
    private QuizAttemptService quizAttemptService;
    @MockitoBean
    private QuizAuthoringValidator quizAuthoringValidator;
    @MockitoBean
    private QuizGradingService quizGradingService;

    private final ListAppender<ILoggingEvent> lines = new ListAppender<>();

    @BeforeEach
    void setUp() {
        lines.start();
        auditLogger().addAppender(lines);

        when(chapterRepository.findById("ch-1")).thenAnswer(call -> Optional.of(chapter()));
        when(chapterRepository.save(any())).thenAnswer(call -> call.getArgument(0));
        when(modelRepository.findById("model-1")).thenAnswer(call -> Optional.of(model()));
        when(modelRepository.save(any())).thenAnswer(call -> call.getArgument(0));
        doAnswer(call -> quiz()).when(mongoTemplate).findOne(any(), eq(QuizEntity.class), anyString());
        doReturn(UpdateResult.acknowledged(0, 0L, null))
                .when(mongoTemplate).updateMulti(any(), any(), eq(QuizEntity.class), anyString());
        when(quizRepository.save(any())).thenAnswer(call -> call.getArgument(0));
        when(fileStorageService.store(any(), any())).thenReturn(ModelFileEntity.builder().id("file-1").name("Lebka").build());
        when(quizGradingService.grade(any(), any()))
                .thenReturn(new QuizGradingService.Graded(1, 1, 100.0, List.of()));
        when(quizResultRepository.findById("result-1"))
                .thenReturn(Optional.of(QuizValidationResult.builder().id("result-1").userId("alice").build()));
    }

    @AfterEach
    void tearDown() {
        auditLogger().detachAppender(lines);
        SecurityContextHolder.clearContext();
    }

    /** Every audited call, with what the trail has to say about it. */
    enum Attempt {
        CREATE_CHAPTER("create", "chapter", null, t -> t.chapters.create(chapter())),
        UPDATE_CHAPTER("update", "chapter", "ch-1", t -> t.chapters.update(chapter())),
        DELETE_CHAPTER("delete", "chapter", "ch-1", t -> t.chapters.delete("ch-1")),
        CREATE_QUIZ("create", "quiz", null, t -> t.quizzes.create(quiz())),
        UPDATE_QUIZ("update", "quiz", "quiz-1", t -> t.quizzes.update(quiz())),
        DELETE_QUIZ("delete", "quiz", "quiz-1", t -> t.quizzes.delete("quiz-1")),
        READ_ANSWER_KEY("read", "quiz", "quiz-1", t -> t.quizzes.requireWithAnswers("quiz-1")),
        CREATE_MODEL("create", "model", null, t -> t.models.upload(List.of(), modelRoot(), "popis", false)),
        UPDATE_MODEL("update", "model", "model-1",
                t -> t.models.update("model-1", List.of(), modelRoot(), "popis", false, STORED)),
        RENAME_MODEL("update", "model", "model-1", t -> t.models.renameKeepingFiles("model-1", "Lebka", STORED)),
        DELETE_MODEL("delete", "model", "model-1", t -> t.models.delete("model-1")),
        SUBMIT_QUIZ("submit", "quiz", "quiz-1", t -> t.results.submit(new QuizSubmissionRequest("quiz-1", List.of())));

        final String action;
        final String type;
        final String id;
        final java.util.function.Consumer<AuditTrailTest> call;

        Attempt(String action, String type, String id, java.util.function.Consumer<AuditTrailTest> call) {
            this.action = action;
            this.type = type;
            this.id = id;
            this.call = call;
        }
    }

    @ParameterizedTest
    @EnumSource(mode = EnumSource.Mode.EXCLUDE, names = "SUBMIT_QUIZ")
    void recordsACallRefusedForAMissingRole(Attempt attempt) {
        logInAs("bart", "ROLE_STUDENT");

        assertThat(failureOf(attempt)).isInstanceOf(AccessDeniedException.class);

        assertOnlyLine("denied", attempt, "missing-role", "bart");
    }

    @Test
    void writesALineWithoutAnIdOrAUserInTheProductionFormat() {
        failureOf(Attempt.CREATE_CHAPTER);

        StructuredLogEncoder encoder = new StructuredLogEncoder();
        encoder.setContext(auditLogger().getLoggerContext());
        encoder.setFormat("ecs");
        encoder.setCharset(StandardCharsets.UTF_8);
        encoder.start();
        String json = new String(encoder.encode(lines.list.getFirst()), StandardCharsets.UTF_8);

        assertThat(json).contains("denied").contains("not-authenticated").contains("mish.audit");
    }

    @ParameterizedTest
    @EnumSource(names = {"UPDATE_CHAPTER", "DELETE_CHAPTER", "UPDATE_QUIZ", "DELETE_QUIZ",
            "UPDATE_MODEL", "RENAME_MODEL", "DELETE_MODEL"})
    void recordsAChangeOfSomeoneElsesContent(Attempt attempt) {
        logInAs("carol", AUTHORING);

        assertThat(failureOf(attempt)).isInstanceOf(BackendException.Forbidden.class);

        assertOnlyLine("denied", attempt, "not-owner", "carol");
    }

    @ParameterizedTest
    @EnumSource(mode = EnumSource.Mode.EXCLUDE, names = "SUBMIT_QUIZ")
    void recordsACallWithNobodySignedIn(Attempt attempt) {
        assertThat(failureOf(attempt)).isInstanceOf(AuthenticationCredentialsNotFoundException.class);

        assertOnlyLine("denied", attempt, "not-authenticated", null);
    }

    @Test
    void recordsASubmissionWithNobodySignedIn() {
        assertThat(failureOf(Attempt.SUBMIT_QUIZ)).isInstanceOf(BackendException.Forbidden.class);

        assertOnlyLine("denied", Attempt.SUBMIT_QUIZ, "not-authenticated", null);
    }

    @Test
    void recordsReadingAnotherStudentsResult() {
        logInAs("bart", "ROLE_STUDENT");

        assertThat(catchThrowable(() -> results.require("result-1"))).isInstanceOf(BackendException.Forbidden.class);

        assertOnlyLine("denied", "read", "quizResult", "result-1", "not-owner", "bart");
    }

    @ParameterizedTest
    @EnumSource(mode = EnumSource.Mode.EXCLUDE, names = "READ_ANSWER_KEY")
    void recordsAWriteThatFailsUnexpectedlyAndPassesTheOriginalExceptionOn(Attempt attempt) {
        logInAs("alice", AUTHORING);
        RuntimeException broken = new IllegalStateException("secret text a user wrote");
        storageFailsWith(broken);

        assertThat(failureOf(attempt)).isSameAs(broken);

        assertOnlyLine("failure", attempt, "error", "alice");
        assertThat(lines.list.getFirst().getKeyValuePairs().toString()).doesNotContain("secret text");
    }

    @ParameterizedTest
    @EnumSource(names = {"UPDATE_CHAPTER", "UPDATE_QUIZ", "UPDATE_MODEL", "RENAME_MODEL"})
    void recordsAConflictOnce(Attempt attempt) {
        // versionedWrites answers null: somebody else saved between the read and the write.
        logInAs("alice", AUTHORING);

        assertThat(failureOf(attempt)).isInstanceOf(BackendException.Conflict.class);

        assertOnlyLine("failure", attempt, "conflict", "alice");
    }

    @Test
    void recordsAConflictVisibleBeforeAnyModelFileIsStoredOnce() {
        logInAs("alice", AUTHORING);

        assertThat(catchThrowable(() -> models.update("model-1", List.of(), modelRoot(), "popis", false, STORED.minusSeconds(1))))
                .isInstanceOf(BackendException.Conflict.class);

        assertOnlyLine("failure", Attempt.UPDATE_MODEL, "conflict", "alice");
    }

    @ParameterizedTest
    @EnumSource(mode = EnumSource.Mode.EXCLUDE, names = "READ_ANSWER_KEY")
    void recordsASuccessfulWriteOnce(Attempt attempt) {
        logInAs("alice", AUTHORING);
        when(versionedWrites.replaceIfUnchanged(any(), any(), any(), anyString())).thenAnswer(call -> call.getArgument(0));
        when(quizResultRepository.save(any())).thenAnswer(call -> call.getArgument(0));

        assertThat(failureOf(attempt)).isNull();

        assertThat(lines.list).hasSize(1);
        assertThat(fields()).containsEntry("event.outcome", "success").containsEntry("event.action", attempt.action);
    }

    /** Changes to existing content whose input is not acceptable. */
    enum InvalidChange {
        CHAPTER(Attempt.UPDATE_CHAPTER, "Název kapitoly", t -> {
            ChapterEntity unnamed = chapter();
            unnamed.setName(" ");
            t.chapters.update(unnamed);
        }),
        QUIZ(Attempt.UPDATE_QUIZ, "Název kvízu", t -> {
            QuizEntity unnamed = quiz();
            unnamed.setName(" ");
            t.quizzes.update(unnamed);
        }),
        MODEL(Attempt.UPDATE_MODEL, "Kořenový soubor",
                t -> t.models.update("model-1", List.of(), null, "popis", false, STORED)),
        MODEL_NAME(Attempt.RENAME_MODEL, "Název modelu",
                t -> t.models.renameKeepingFiles("model-1", " ", STORED));

        final Attempt attempt;
        final String message;
        final java.util.function.Consumer<AuditTrailTest> call;

        InvalidChange(Attempt attempt, String message, java.util.function.Consumer<AuditTrailTest> call) {
            this.attempt = attempt;
            this.message = message;
            this.call = call;
        }
    }

    @ParameterizedTest
    @EnumSource
    void recordsAnInvalidChangeOfSomeoneElsesContentAsDenied(InvalidChange change) {
        logInAs("carol", AUTHORING);

        assertThat(catchThrowable(() -> change.call.accept(this))).isInstanceOf(BackendException.Forbidden.class);

        assertOnlyLine("denied", change.attempt, "not-owner", "carol");
    }

    @ParameterizedTest
    @EnumSource
    void tellsTheAuthorWhatIsWrongWithAnInvalidChange(InvalidChange change) {
        logInAs("alice", AUTHORING);

        assertThat(catchThrowable(() -> change.call.accept(this)))
                .isInstanceOf(BackendException.Validation.class).hasMessageContaining(change.message);

        assertThat(lines.list).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(names = {"UPDATE_CHAPTER", "UPDATE_QUIZ", "UPDATE_MODEL", "RENAME_MODEL"})
    void recordsAnUpdateWhoseTargetWasDeletedBeforeTheSave(Attempt attempt) {
        logInAs("alice", AUTHORING);
        everythingIsDeleted();

        assertThat(failureOf(attempt)).isInstanceOf(BackendException.NotFound.class)
                .hasMessageContaining("s ID " + attempt.id);

        assertOnlyLine("failure", attempt, "deleted", "alice");
    }

    @ParameterizedTest
    @EnumSource(names = {"UPDATE_CHAPTER", "UPDATE_QUIZ", "UPDATE_MODEL", "RENAME_MODEL"})
    void recordsAnUpdateWhoseTargetWasDeletedMeanwhile(Attempt attempt) {
        logInAs("alice", AUTHORING);
        // The conditional write matches nothing, and by then there is nothing left to read either.
        when(versionedWrites.replaceIfUnchanged(any(), any(), any(), anyString())).thenAnswer(call -> {
            everythingIsDeleted();
            return null;
        });

        assertThat(failureOf(attempt)).isInstanceOf(BackendException.NotFound.class);

        assertOnlyLine("failure", attempt, "deleted", "alice");
    }

    @Test
    void namesTheChapterThatWasStoredBeforeItsCreationFailed() {
        logInAs("alice", AUTHORING);
        when(chapterRepository.save(any())).thenAnswer(call -> {
            ChapterEntity stored = call.getArgument(0);
            stored.setId("ch-new");
            return stored;
        });
        doThrow(new IllegalStateException("index is down"))
                .when(fullTextSearchService).index(any(), any(), any(), any());

        failureOf(Attempt.CREATE_CHAPTER);

        assertOnlyLine("failure", "create", "chapter", "ch-new", "error", "alice");
    }

    @Test
    void leavesOutInputTheUserIsAskedToCorrect() {
        logInAs("alice", AUTHORING);
        ChapterEntity unnamed = chapter();
        unnamed.setName(" ");
        doThrow(new BackendException.Validation("Časový limit kvízu vypršel."))
                .when(quizAttemptService).requireInFlight("quiz-1");

        assertThat(catchThrowable(() -> chapters.update(unnamed))).isInstanceOf(BackendException.Validation.class);
        assertThat(failureOf(Attempt.SUBMIT_QUIZ)).isInstanceOf(BackendException.Validation.class);

        assertThat(lines.list).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(names = {"DELETE_CHAPTER", "DELETE_QUIZ", "DELETE_MODEL", "READ_ANSWER_KEY"})
    void leavesOutDeletingOrReadingWhatIsAlreadyGone(Attempt attempt) {
        logInAs("alice", AUTHORING);
        everythingIsDeleted();

        assertThat(failureOf(attempt)).isInstanceOf(BackendException.NotFound.class);

        assertThat(lines.list).isEmpty();
    }

    @Test
    void leavesOutAnUpdateReferringToSomethingThatDoesNotExist() {
        logInAs("alice", AUTHORING);
        when(modelRepository.findById("model-1")).thenReturn(Optional.empty());
        doThrow(new BackendException.NotFound("Otázka 1 odkazuje na model, který neexistuje."))
                .when(quizAuthoringValidator).validate(any(), any());

        assertThat(failureOf(Attempt.UPDATE_CHAPTER)).isInstanceOf(BackendException.NotFound.class);
        assertThat(failureOf(Attempt.UPDATE_QUIZ)).isInstanceOf(BackendException.NotFound.class);

        assertThat(lines.list).isEmpty();
    }

    @Test
    void leavesOutAReadThatFailsForATechnicalReason() {
        logInAs("alice", AUTHORING);
        RuntimeException broken = new IllegalStateException("down");
        when(quizResultRepository.findById("result-1")).thenThrow(broken);

        assertThat(catchThrowable(() -> results.require("result-1"))).isSameAs(broken);

        assertThat(lines.list).isEmpty();
    }

    private void everythingIsDeleted() {
        when(chapterRepository.findById("ch-1")).thenReturn(Optional.empty());
        when(modelRepository.findById("model-1")).thenReturn(Optional.empty());
        doReturn(null).when(mongoTemplate).findOne(any(), eq(QuizEntity.class), anyString());
    }

    /** Breaks the step that writes, on every path; everything before it still works. */
    private void storageFailsWith(RuntimeException broken) {
        when(chapterRepository.save(any())).thenThrow(broken);
        when(quizRepository.save(any())).thenThrow(broken);
        when(modelRepository.save(any())).thenThrow(broken);
        when(quizResultRepository.save(any())).thenThrow(broken);
        when(versionedWrites.replaceIfUnchanged(any(), any(), any(), anyString())).thenThrow(broken);
        doThrow(broken).when(chapterRepository).deleteById(anyString());
        doThrow(broken).when(quizRepository).deleteById(anyString());
        doThrow(broken).when(modelRepository).deleteById(anyString());
        doThrow(broken).when(mongoTemplate).updateMulti(any(), any(), eq(QuizEntity.class), anyString());
    }

    private Throwable failureOf(Attempt attempt) {
        return catchThrowable(() -> attempt.call.accept(this));
    }

    private void assertOnlyLine(String outcome, Attempt attempt, String reason, String userId) {
        assertOnlyLine(outcome, attempt.action, attempt.type, attempt.id, reason, userId);
    }

    private void assertOnlyLine(String outcome, String action, String type, String id, String reason, String userId) {
        assertThat(lines.list).hasSize(1);
        Map<String, Object> expected = new HashMap<>();
        expected.put("event.dataset", "mish.audit");
        expected.put("event.outcome", outcome);
        expected.put("event.action", action);
        expected.put("mish.entity.type", type);
        expected.put("mish.entity.id", id);
        expected.put("mish.reason", reason);
        expected.put("user.id", userId);
        assertThat(fields()).isEqualTo(expected);
    }

    private Map<String, Object> fields() {
        Map<String, Object> fields = new HashMap<>();
        for (KeyValuePair pair : lines.list.getFirst().getKeyValuePairs()) {
            fields.put(pair.key, pair.value);
        }
        return fields;
    }

    private static Logger auditLogger() {
        return (Logger) LoggerFactory.getLogger("mish.audit");
    }

    private static void logInAs(String userId, String... authorities) {
        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken(userId, "n/a", authorities));
    }

    private static ChapterEntity chapter() {
        return ChapterEntity.builder().id("ch-1").name("Mozek").content("obsah").modelIds(List.of("model-1"))
                .creatorId("alice").updated(STORED).build();
    }

    private static QuizEntity quiz() {
        return QuizEntity.builder().id("quiz-1").name("Kvíz").questions(List.of()).answers(List.of())
                .creatorId("alice").updated(STORED).build();
    }

    private static QuickModelEntity model() {
        return QuickModelEntity.builder().id("model-1").name("Lebka").creatorId("alice").updated(STORED).build();
    }

    private static InputFileDesc modelRoot() {
        InputFileDesc root = new InputFileDesc();
        root.setFileSenseType(FileSenseType.MODEL);
        return root;
    }
}
