package gg.moonrise.hawkeye.core.update;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import gg.moonrise.hawkeye.entity.update.BuildInfo;
import gg.moonrise.hawkeye.entity.update.PublishedBuild;
import java.io.IOException;
import java.util.Locale;
import java.util.function.Function;
import org.jetbrains.annotations.NotNull;

/** Reads {@code hawkeye-build.json} and {@code hawkeye-update.json}; {@code build.gradle.kts} writes both. */
final class BuildInfoJson {

    private BuildInfoJson() {
    }

    static @NotNull BuildInfo build(@NotNull String json) throws IOException {
        return read(json, BuildInfoJson::build);
    }

    static @NotNull PublishedBuild published(@NotNull String json) throws IOException {
        return read(json, object -> new PublishedBuild(build(object),
                object.get("sha256").getAsString().toLowerCase(Locale.ROOT)));
    }

    private static @NotNull BuildInfo build(@NotNull JsonObject object) {
        return new BuildInfo(object.get("version").getAsString(), object.get("committed").getAsLong(),
                object.get("minecraft").getAsString(), object.get("java").getAsInt());
    }

    /** Gson answers a missing key with null and a wrong type or broken JSON with one of several exceptions. */
    private static <T> @NotNull T read(@NotNull String json, @NotNull Function<JsonObject, T> reader)
            throws IOException {
        try {
            return reader.apply(JsonParser.parseString(json).getAsJsonObject());
        } catch (RuntimeException e) {
            throw new IOException("not the description of a Hawkeye build", e);
        }
    }
}
