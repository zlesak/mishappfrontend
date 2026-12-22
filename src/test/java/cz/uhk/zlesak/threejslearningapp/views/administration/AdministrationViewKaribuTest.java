package cz.uhk.zlesak.threejslearningapp.views.administration;

import com.github.mvysny.kaributesting.v10.MockVaadin;
import com.vaadin.flow.component.Component;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.html.H1;
import com.vaadin.flow.component.html.H2;
import com.vaadin.flow.component.html.Span;
import com.vaadin.flow.component.tabs.TabSheet;
import com.vaadin.flow.router.Location;
import com.vaadin.flow.router.NavigationTrigger;
import cz.uhk.zlesak.threejslearningapp.backend.service.CurrentUserProvider;
import cz.uhk.zlesak.threejslearningapp.components.listItems.EntityRow;
import cz.uhk.zlesak.threejslearningapp.domain.chapter.ChapterEntity;
import cz.uhk.zlesak.threejslearningapp.domain.common.PageResult;
import cz.uhk.zlesak.threejslearningapp.domain.model.ModelFileEntity;
import cz.uhk.zlesak.threejslearningapp.domain.model.QuickModelEntity;
import cz.uhk.zlesak.threejslearningapp.domain.quiz.QuickQuizEntity;
import cz.uhk.zlesak.threejslearningapp.services.ChapterService;
import cz.uhk.zlesak.threejslearningapp.services.ModelService;
import cz.uhk.zlesak.threejslearningapp.services.QuizService;
import cz.uhk.zlesak.threejslearningapp.testsupport.KaribuSpringTestSupport;
import cz.uhk.zlesak.threejslearningapp.testsupport.OAuthTestConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.List;

import static cz.uhk.zlesak.threejslearningapp.testsupport.VaadinTestSupport.findAll;
import static cz.uhk.zlesak.threejslearningapp.testsupport.VaadinTestSupport.findButtonByText;
import static cz.uhk.zlesak.threejslearningapp.testsupport.VaadinTestSupport.findFirst;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@ActiveProfiles("test")
@Import(OAuthTestConfig.class)
class AdministrationViewKaribuTest {
    @Autowired
    private ApplicationContext applicationContext;

    @MockitoBean
    private ChapterService chapterService;

    @MockitoBean
    private ModelService modelService;

    @MockitoBean
    private QuizService quizService;

    @BeforeEach
    void setUp() {
        when(chapterService.readEntities(any())).thenReturn(new PageResult<>(List.of(chapter()), 1L, 0));
        when(modelService.readEntities(any())).thenReturn(new PageResult<>(List.of(model()), 1L, 0));
        when(quizService.readEntities(any())).thenReturn(new PageResult<>(List.of(quiz()), 1L, 0));
        KaribuSpringTestSupport.setUp(applicationContext);
    }

    @AfterEach
    void tearDown() {
        KaribuSpringTestSupport.tearDown();
    }

    @Test
    void selectedTabShouldDriveCreateButtonTextAndListingRefresh() {
        AdministrationView view = new AdministrationView(chapterService, modelService, quizService, new CurrentUserProvider());
        UI.getCurrent().add(view);

        TabSheet tabSheet = findFirst(view, TabSheet.class);
        Button createChapterButton = findButtonByText(view, "Vytvořit kapitolu");

        assertEquals(0, tabSheet.getSelectedIndex());
        assertEquals("Vytvořit kapitolu", createChapterButton.getText());

        tabSheet.setSelectedIndex(1);

        assertEquals("Vytvořit model", createChapterButton.getText());
        verify(modelService, atLeastOnce()).readEntities(any());

        tabSheet.setSelectedIndex(2);

        assertEquals("Vytvořit kvíz", createChapterButton.getText());
        verify(quizService, atLeastOnce()).readEntities(any());

        tabSheet.setSelectedIndex(0);

        assertEquals("Vytvořit kapitolu", createChapterButton.getText());
        verify(chapterService, atLeastOnce()).readEntities(any());
    }

    /**
     * Goes through the router and never touches the tabs. Switching away and back loads the chapters
     * through the selection listener, which hides an administration centre that opens empty.
     */
    @Test
    void openingTheAdministrationCentreLoadsTheChaptersOnce() {
        AdministrationView view = openAdministration("administration");

        TabSheet tabSheet = findFirst(view, TabSheet.class);
        assertEquals("Kapitoly (1)", tabSheet.getTabAt(0).getLabel());
        assertEquals(List.of("Kosti"), rowNames(view));
        verify(chapterService, times(1)).readEntities(any());
        verify(modelService, never()).readEntities(any());
        verify(quizService, never()).readEntities(any());
    }

    @Test
    void openingTheAdministrationCentreWithAQueryLoadsTheChaptersOnce() {
        AdministrationView view = openAdministration("administration?from=menu");

        assertEquals(List.of("Kosti"), rowNames(view));
        verify(chapterService, times(1)).readEntities(any());
    }

    /**
     * Choosing the menu item while already there reuses the view. The listing is attached by then, so
     * the router reaches it on its own and nothing may load it a second time.
     */
    @Test
    void navigatingToTheOpenAdministrationCentreReloadsTheChaptersOnce() {
        AdministrationView view = openAdministration("administration");
        clearInvocations(chapterService);

        assertSame(view, openAdministration("administration?again"));

        assertEquals(List.of("Kosti"), rowNames(view));
        verify(chapterService, times(1)).readEntities(any());
    }

    @Test
    void returningToTheAdministrationCentreLoadsTheChaptersOnce() {
        AdministrationView first = openAdministration("administration");
        navigate("accessibility");
        clearInvocations(chapterService);

        AdministrationView second = openAdministration("administration");

        assertNotSame(first, second);
        assertEquals(List.of("Kosti"), rowNames(second));
        verify(chapterService, times(1)).readEntities(any());
    }

    @Test
    void eachOtherTabLoadsOnceWhenSelected() {
        AdministrationView view = openAdministration("administration");
        TabSheet tabSheet = findFirst(view, TabSheet.class);

        tabSheet.setSelectedIndex(1);
        MockVaadin.clientRoundtrip(false);
        tabSheet.setSelectedIndex(2);
        MockVaadin.clientRoundtrip(false);

        assertEquals("Modely (1)", tabSheet.getTabAt(1).getLabel());
        assertEquals("Kvízy (1)", tabSheet.getTabAt(2).getLabel());
        verify(modelService, times(1)).readEntities(any());
        verify(quizService, times(1)).readEntities(any());
        verify(chapterService, times(1)).readEntities(any());
    }

    @Test
    void view_createButtonShouldBeEnabledInitially() {
        AdministrationView view = new AdministrationView(chapterService, modelService, quizService, new CurrentUserProvider());
        UI.getCurrent().add(view);

        Button createButton = findButtonByText(view, "Vytvořit kapitolu");

        assertTrue(createButton.isEnabled());
    }

    @Test
    void view_tabSheetShouldHaveThreeTabs() {
        AdministrationView view = new AdministrationView(chapterService, modelService, quizService, new CurrentUserProvider());
        UI.getCurrent().add(view);

        TabSheet tabSheet = findFirst(view, TabSheet.class);

        assertEquals(3, tabSheet.getTabCount());
    }

    @Test
    void theScreenHasOneHeadingAndTheListingsInsideItHaveNone() {
        AdministrationView view = new AdministrationView(chapterService, modelService, quizService, new CurrentUserProvider());
        UI.getCurrent().add(view);

        List<H1> headings = findAll(view, H1.class).stream().filter(Component::isVisible).toList();

        assertEquals(1, headings.size());
        assertEquals("Administrační centrum", headings.getFirst().getText());
    }

    @Test
    void tabLabelsCarryTheNumberOfItems() {
        // A count in the label, not a badge: a number of chapters is a quantity, not a state.
        AdministrationView view = new AdministrationView(chapterService, modelService, quizService, new CurrentUserProvider());
        UI.getCurrent().add(view);

        TabSheet tabSheet = findFirst(view, TabSheet.class);
        tabSheet.setSelectedIndex(1);
        MockVaadin.clientRoundtrip(false);
        tabSheet.setSelectedIndex(0);
        MockVaadin.clientRoundtrip(false);

        assertEquals("Kapitoly (1)", tabSheet.getTabAt(0).getLabel());
        assertEquals("Modely (1)", tabSheet.getTabAt(1).getLabel());
    }

    @Test
    void relabellingTheSuffixButtonIsAlsoAnnounced() {
        AdministrationView view = new AdministrationView(chapterService, modelService, quizService, new CurrentUserProvider());
        UI.getCurrent().add(view);

        TabSheet tabSheet = findFirst(view, TabSheet.class);
        tabSheet.setSelectedIndex(2);

        Span announcement = findAll(view, Span.class).stream()
                .filter(span -> "status".equals(span.getElement().getAttribute("role")))
                .filter(span -> span.getText() != null && span.getText().startsWith("Hlavní akce"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("The change of the primary action is not announced"));

        assertTrue(announcement.getText().contains("Vytvořit kvíz"));
    }

    private AdministrationView openAdministration(String location) {
        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken("teacher", "n/a", "ROLE_TEACHER"));
        navigate(location);
        return findFirst(UI.getCurrent(), AdministrationView.class);
    }

    /** UI.navigate() only asks the browser to navigate; this is what runs once the browser answers. */
    private void navigate(String location) {
        UI ui = UI.getCurrent();
        ui.getInternals().getRouter().navigate(ui, new Location(location), NavigationTrigger.CLIENT_SIDE);
        MockVaadin.clientRoundtrip(false);
        MockVaadin.clientRoundtrip(false);
    }

    private List<String> rowNames(AdministrationView view) {
        return findAll(view, EntityRow.class).stream()
                .flatMap(row -> findAll(row, H2.class).stream())
                .map(H2::getText)
                .toList();
    }

    private ChapterEntity chapter() {
        return ChapterEntity.builder()
                .id("chapter-1")
                .name("Kosti")
                .creatorId("teacher")
                .build();
    }

    private QuickModelEntity model() {
        return QuickModelEntity.builder()
                .model(ModelFileEntity.builder().id("file-1").name("Lebka").build())
                .build();
    }

    private QuickQuizEntity quiz() {
        return QuickQuizEntity.builder()
                .id("quiz-1")
                .name("Lebka test")
                .timeLimit(10)
                .build();
    }
}
