package io.github.brov3r.bettermap.map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.brov3r.bettermap.map.MapScene.Person;
import io.github.brov3r.bettermap.map.MapScene.Point;
import io.github.brov3r.bettermap.map.MapSession.Category;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;

class MapLocaleTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void allCatalogsHaveTheSameKeysAndAcceptTheSameArguments() throws IOException {
        JsonNode english = catalog("en");
        assertTrue(english.has("tab.route"));
        for (String language : List.of("en", "cn", "de", "es", "fr", "jp", "pt", "ptbr", "ru")) {
            JsonNode translated = catalog(language);
            assertEquals(english.size(), translated.size(), language);
            english.fieldNames().forEachRemaining(key -> {
                String label = language + " " + key;
                JsonNode value = translated.path(key);
                assertTrue(value.isTextual(), label);
                assertFalse(value.asText().isBlank(), label);
                String formatted = String.format(Locale.ROOT, value.asText(), "ARGUMENT");
                assertEquals(english.get(key).asText().contains("%s"), formatted.contains("ARGUMENT"), label);
            });
        }
    }

    @Test
    void localizedPinNamesAreSearchableWithoutRenamingSavedPins() throws IOException {
        JsonNode catalog = catalog("de");
        Point origin = new Point(1, 1);
        Point death = new Point(30, 30);
        MapScene scene = new MapScene(List.of(), List.of(), List.of(),
                List.of(new Person("Local", origin, 0, true)));
        MapSession session = new MapSession(scene, null, key -> catalog.get(key).asText());
        session.automatic(Category.DEATH, death);
        MapSession.Pin marker = session.pins().getFirst();
        assertEquals("Letzter Tod", session.pinLabel(marker));
        assertEquals(death, session.find("letzter"));
        assertEquals(death, session.find("Last death"));
        assertEquals("Last death", marker.name());
        session.addPin("Marker 1", origin);
        assertEquals("Marker 2", session.addPin("", origin).name());
        assertEquals("Marker 1", session.pinLabel(session.pins().get(1)));
    }

    private static JsonNode catalog(String language) throws IOException {
        try (InputStream stream = MapLocaleTest.class.getResourceAsStream("/lang/" + language + ".json")) {
            assertNotNull(stream, language);
            return JSON.readTree(stream);
        }
    }
}
