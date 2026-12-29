package dev.createfaults.core;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.createfaults.precision.WorkshopPages;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

class WorkshopTextTest {
    private static final Pattern FORMAT = Pattern.compile("%%|%(?:[1-9][0-9]*[$])?s");
    private static final String MANUAL = "create_faults.manual.";

    private JsonObject translations(String language) throws IOException {
        var source = getClass().getResourceAsStream("/assets/create_faults/lang/" + language + ".json");
        assertNotNull(source, language);
        try (var reader = new InputStreamReader(source, StandardCharsets.UTF_8)) {
            return JsonParser.parseReader(reader).getAsJsonObject();
        }
    }

    private static List<String> arguments(String key, String value) {
        assertFalse(value.isBlank(), key);
        assertFalse(FORMAT.matcher(value).replaceAll("").contains("%"), key + " has an unescaped %");
        return FORMAT.matcher(value).results().map(MatchResult::group)
            .filter(token -> !token.equals("%%")).sorted().toList();
    }

    @Test void bothLanguagesKeepTheSameArgumentsAndWearLabel() throws IOException {
        var zh = translations("zh_cn");
        var en = translations("en_us");
        assertEquals(zh.keySet(), en.keySet());
        for (String key : zh.keySet())
            assertEquals(arguments(key, zh.get(key).getAsString()), arguments(key, en.get(key).getAsString()), key);
        assertEquals("耐磨系数 %s", zh.get("create_faults.goggles.robustness").getAsString());
        assertEquals("Wear resistance %s", en.get("create_faults.goggles.robustness").getAsString());
    }

    @Test void keepDetailsInTheHandbookAndLabelsCompact() throws IOException {
        for (String language : List.of("zh_cn", "en_us")) {
            var text = translations(language);
            for (int page = 1; page <= WorkshopPages.COUNT; page++) {
                var id = MANUAL + page;
                assertTrue(text.has(id), id);
                assertTrue(text.get(id).getAsString().contains("\n\n"), id + " needs a title and a body");
            }
            // Fast source check. The network client separately measures rendered text in pixels.
            int limit = language.equals("zh_cn") ? 30 : 48;
            for (String key : text.keySet()) {
                if (key.startsWith(MANUAL)) continue;
                var value = text.get(key).getAsString().replace("%%", "%");
                assertFalse(value.contains("\n"), key);
                assertTrue(value.codePointCount(0, value.length()) <= limit, key + " " + value);
            }
        }
    }
}
