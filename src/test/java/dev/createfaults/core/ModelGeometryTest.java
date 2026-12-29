package dev.createfaults.core;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.InputStreamReader;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.net.JarURLConnection;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.*;

/** Check the actual resource pack without starting the Minecraft client. */
class ModelGeometryTest {
    private record Face(int element, String side, float plane, float u0, float u1, float v0, float v1) {
        boolean overlaps(Face other) {
            return side.equals(other.side) && plane == other.plane
                && Math.max(u0, other.u0) < Math.min(u1, other.u1)
                && Math.max(v0, other.v0) < Math.min(v1, other.v1);
        }

        boolean overlapsShaftEnd() {
            if (!(side.equals("down") && plane == 0 || side.equals("up") && plane == 16)) return false;
            // Create's 4 x 4 vertical shaft sweeps a disk of radius sqrt(2² + 2²) as it rotates.
            double du = Math.clamp(8f, u0, u1) - 8;
            double dv = Math.clamp(8f, v0, v1) - 8;
            return du * du + dv * dv < 8;
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"block/purifier", "block/blender", "block/sorting_depot"})
    void modelHasValidSurfaces(String name) throws Exception {
        String path = "/assets/create_faults/models/" + name + ".json";
        var stream = getClass().getResourceAsStream(path);
        assertNotNull(stream, path);
        JsonObject model;
        try (var reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            model = JsonParser.parseReader(reader).getAsJsonObject();
        }

        var textures = model.getAsJsonObject("textures");
        assertTrue(textures.has("particle"), name);
        var checked = new HashSet<String>();
        for (String key : textures.keySet()) checkTexture(textures, "#" + key, checked);

        var faces = new ArrayList<Face>();
        var conflicts = new ArrayList<String>();
        int index = 0;
        for (var entry : model.getAsJsonArray("elements")) {
            var box = entry.getAsJsonObject();
            String label = name + " element " + ++index;
            assertFalse(box.has("rotation"), label + " needs a rotated-face intersection test");
            var from = coordinates(box, "from", 3, label);
            var to = coordinates(box, "to", 3, label);
            for (int i = 0; i < 3; i++) assertTrue(from[i] < to[i], label + " has zero or negative size");
            var surfaces = box.getAsJsonObject("faces");
            assertFalse(surfaces.keySet().isEmpty(), label + " has no faces");
            for (var surface : surfaces.entrySet()) {
                String side = surface.getKey();
                var data = surface.getValue().getAsJsonObject();
                checkTexture(textures, data.get("texture").getAsString(), checked);
                // Missing UVs default to the projected box coordinates, already checked above.
                if (data.has("uv")) {
                    var uv = coordinates(data, "uv", 4, label + " " + side);
                    assertTrue(uv[0] != uv[2] && uv[1] != uv[3], label + " " + side + " has collapsed UVs");
                }
                if (data.has("rotation"))
                    assertTrue(Set.of(0, 90, 180, 270).contains(data.get("rotation").getAsInt()), label + " UV rotation");

                int axis = switch (side) {
                    case "west", "east" -> 0;
                    case "down", "up" -> 1;
                    case "north", "south" -> 2;
                    default -> throw new AssertionError(label + " invalid direction " + side);
                };
                int u = (axis + 1) % 3, v = (axis + 2) % 3;
                boolean negative = side.equals("west") || side.equals("down") || side.equals("north");
                var face = new Face(index, side, negative ? from[axis] : to[axis], from[u], to[u], from[v], to[v]);
                for (var previous : faces)
                    if (face.overlaps(previous)) conflicts.add(label + " " + side + " overlaps element " + previous.element);
                if (!name.equals("block/sorting_depot") && face.overlapsShaftEnd())
                    conflicts.add(label + " " + side + " overlaps the rotating shaft");
                faces.add(face);
            }
        }
        assertFalse(faces.isEmpty(), name);
        assertTrue(conflicts.isEmpty(), () -> String.join("\n", conflicts));
    }

    private BufferedImage texture(String key, int width, int height) throws Exception {
        try (var stream = getClass().getResourceAsStream("/assets/create_faults/textures/" + key + ".png")) {
            assertNotNull(stream, key);
            var image = ImageIO.read(stream);
            assertNotNull(image, key);
            assertEquals(width, image.getWidth(), key);
            assertEquals(height, image.getHeight(), key);
            return image;
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"bearing_blank", "precision_bushing", "andesite_alloy_powder", "workshop_manual",
        "diamond_charge", "unfinished_machine", "sample_bag", "reinforced_sample_bag", "product_bag"})
    void spritesUseDedicatedTexturesAndHardPixelEdges(String id) throws Exception {
        String path = "/assets/create_faults/models/item/" + id + ".json";
        try (var stream = getClass().getResourceAsStream(path)) {
            assertNotNull(stream, id);
            var root = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
            assertEquals("minecraft:item/generated", root.get("parent").getAsString());
            assertEquals("create_faults:item/" + id, root.getAsJsonObject("textures").get("layer0").getAsString());
        }
        var icon = texture("item/" + id, 16, 16);
        int solid = 0;
        for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) {
            int alpha = icon.getRGB(x,y) >>> 24;
            assertTrue(alpha == 0 || alpha == 255, id);
            if (alpha == 255) solid++;
        }
        assertTrue(solid >= 48 && solid < 240, id);
    }

    @Test void panelTexturesCoverTheExistingMenusWithoutScaling() throws Exception {
        texture("gui/blender", 212, 228);
        texture("gui/purifier", 212, 228);
        texture("gui/assay", 292, 222);
        texture("gui/recipes", 302, 220);
        texture("gui/recipe_preview", 134, 99);
        texture("gui/keys", 160, 180);
    }

    private static float[] coordinates(JsonObject object, String key, int size, String label) {
        var values = object.getAsJsonArray(key);
        assertEquals(size, values.size(), label + " " + key);
        float[] result = new float[size];
        for (int i = 0; i < size; i++) {
            result[i] = values.get(i).getAsFloat();
            assertTrue(result[i] >= 0 && result[i] <= 16, label + " " + key + " out of bounds " + values);
        }
        return result;
    }

    private void checkTexture(JsonObject textures, String ref, Set<String> checked) throws Exception {
        var seen = new HashSet<String>();
        while (ref.startsWith("#")) {
            assertTrue(seen.add(ref), "Cyclic texture alias " + ref);
            String key = ref.substring(1);
            assertTrue(textures.has(key), "Undefined texture " + ref);
            ref = textures.get(key).getAsString();
        }
        if (!checked.add(ref)) return;
        assertTrue(ref.matches("[a-z0-9_.-]+:[a-z0-9_./-]+"), "Invalid texture ID " + ref);
        String path = "assets/" + ref.replace(":", "/textures/") + ".png";
        if (getClass().getResource("/" + path) != null) return;
        assertTrue(ref.startsWith("minecraft:"), "Missing " + path);

        // ModDev's JUnit classpath can omit the generated vanilla client resources next to the game jar.
        var marker = getClass().getResource("/net/minecraft/world/item/ItemStack.class");
        assertNotNull(marker, "Minecraft is missing from the test classpath");
        var game = Path.of(((JarURLConnection) marker.openConnection()).getJarFileURL().toURI());
        String assets = game.getFileName().toString().replace(".jar", "-client-extra-aka-minecraft-resources.jar");
        try (var archive = new ZipFile(game.resolveSibling(assets).toFile())) {
            assertNotNull(archive.getEntry(path), "Missing " + path);
        }
    }

    @Test void rejectsOverlapsButAllowsSharedEdgesAndOpposingNormals() {
        var top = new Face(1, "up", 16, 4, 6, 7, 9);
        assertTrue(top.overlaps(new Face(2, "up", 16, 5, 9, 8, 10)));
        assertFalse(top.overlaps(new Face(2, "up", 16, 6, 9, 7, 9)));
        assertFalse(top.overlaps(new Face(2, "down", 16, 4, 6, 7, 9)));
        assertTrue(top.overlapsShaftEnd(), "Rotated corners extend past the unrotated shaft");
        assertTrue(new Face(2, "down", 0, 6, 10, 6, 10).overlapsShaftEnd());
        assertFalse(new Face(2, "up", 16, 4, 6, 4, 6).overlapsShaftEnd(), "Corner only touches the swept disk");
        assertFalse(new Face(2, "up", 15, 6, 10, 6, 10).overlapsShaftEnd());
    }
}
