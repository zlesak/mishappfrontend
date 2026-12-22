package cz.uhk.zlesak.threejslearningapp.common.logging;

import cz.uhk.zlesak.threejslearningapp.backend.service.ChapterBackendService;
import cz.uhk.zlesak.threejslearningapp.backend.service.ModelBackendService;
import cz.uhk.zlesak.threejslearningapp.backend.service.QuizBackendService;
import cz.uhk.zlesak.threejslearningapp.backend.service.QuizResultBackendService;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PreAuthorize;

import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** Keeps a guarded method added later from refusing people without leaving a trace. */
class AuditedCoverageTest {

    @Test
    void everyRoleCheckedServiceMethodIsAudited() {
        assertThat(Stream.of(ChapterBackendService.class, QuizBackendService.class, ModelBackendService.class,
                        QuizResultBackendService.class)
                .flatMap(service -> Stream.of(service.getDeclaredMethods()))
                .filter(method -> method.isAnnotationPresent(PreAuthorize.class))
                .filter(method -> !method.isAnnotationPresent(Audited.class))
                .map(method -> method.getName()))
                // A step of deleting a chapter, whose own entry covers it.
                .containsExactly("detachFromChapter");
    }
}
