package cz.uhk.zlesak.threejslearningapp.components.commonComponents;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.vaadin.flow.dom.impl.ThemeListImpl;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StatusBadgeTest {

    @Test
    void aBadgeAlwaysCarriesTheLumoBadgeTheme() {
        StatusBadge badge = new StatusBadge("Nezodpovězeno");

        assertEquals("Nezodpovězeno", badge.getText());
        assertTrue(badge.getElement().getThemeList().contains("badge"));
    }

    @Test
    void theToneOnlyDecoratesTheWord() {
        StatusBadge badge = new StatusBadge("Nezodpovězeno", StatusBadge.Tone.WARNING);

        assertTrue(badge.getElement().getThemeList().contains("badge"));
        assertTrue(badge.getElement().getThemeList().contains("contrast"));
        assertEquals("Nezodpovězeno", badge.getText());
    }

    /**
     * Vaadin splits "badge contrast" with a warning in the log and says it may stop doing so. The theme
     * ends up the same either way, so the warning is the only thing there is to check.
     */
    @Test
    void everyThemeNameIsAddedOnItsOwn() {
        // Vaadin warns about each value once per JVM; without this an earlier test would hide it.
        ((Set<?>) ReflectionTestUtils.getField(ThemeListImpl.class, "warnedValues")).clear();
        Logger logger = (Logger) LoggerFactory.getLogger(ThemeListImpl.class);
        ListAppender<ILoggingEvent> log = new ListAppender<>();
        log.start();
        logger.addAppender(log);
        try {
            for (StatusBadge.Tone tone : StatusBadge.Tone.values()) {
                new StatusBadge("Nezodpovězeno", tone);
            }
        } finally {
            logger.detachAppender(log);
        }

        assertEquals(List.of(), log.list.stream().map(ILoggingEvent::getFormattedMessage).toList());
    }

    @Test
    void aBadgeWithoutAWordIsRejected() {
        // Colour alone is not information. A badge that says nothing is a coloured pill that a reader
        // who is listening, or who cannot tell the hues apart, gets nothing from at all.
        assertThrows(IllegalArgumentException.class, () -> new StatusBadge("  "));
        assertThrows(IllegalArgumentException.class, () -> new StatusBadge(null));
    }
}
