package cz.uhk.zlesak.threejslearningapp;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The views are laid out with {@code LumoUtility} classes. Without the stylesheet behind them the class names
 * still end up in the page, nothing fails, and the layout silently falls apart.
 */
class AppThemeStylesTest {
    private static final Path STYLES = Path.of("src/main/frontend/themes/threejslearningapp/styles.css");

    @Test
    void themeImportsLumoUtilityClassesBeforeItsOwnStyles() throws IOException {
        String css = Files.readString(STYLES).replaceAll("(?s)/\\*.*?\\*/", "");

        assertThat(Pattern.compile("@import\\s+(?:url\\()?['\"]([^'\"]+)['\"]").matcher(css).results()
                .map((MatchResult result) -> result.group(1)))
                .as("utility classes first, so the application's own classes can override them")
                .startsWith("@vaadin/vaadin-lumo-styles/utility.css");
    }
}
