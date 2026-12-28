package gg.moonrise.hawkeye.core.diagnostic.webhook;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import gg.moonrise.hawkeye.entity.disk.DiskAlert;
import gg.moonrise.hawkeye.entity.disk.DiskSpace;
import gg.moonrise.hawkeye.entity.disk.DiskTrend;
import gg.moonrise.hawkeye.util.text.ByteSizes;
import gg.moonrise.hawkeye.util.text.Durations;
import java.time.Instant;
import org.jetbrains.annotations.NotNull;

/** The Discord message for a {@link DiskAlert}: one embed with the disk, its free space and where it is heading. */
final class DiskPayload {

    private static final int HIGH_COLOR = 0xE74C3C;
    private static final int FILLING_COLOR = 0xF1C40F;
    private static final int RECOVERED_COLOR = 0x2ECC71;
    private static final int MAX_TITLE = 256;

    private DiskPayload() {
    }

    /**
     * The JSON part.
     *
     * @param alert      what happened
     * @param serverName the server that tells it ({@code server.name})
     * @param storage    the database's engine ({@code storage.type})
     * @param millis     when, Unix milliseconds
     * @return the {@code payload_json} object
     */
    static @NotNull JsonObject json(@NotNull DiskAlert alert, @NotNull String serverName, @NotNull String storage,
            long millis) {
        DiskSpace space = alert.space();
        JsonObject embed = new JsonObject();
        embed.addProperty("title", DiscordPayload.cut(title(alert), MAX_TITLE));
        embed.addProperty("color", switch (alert.kind()) {
            case HIGH -> HIGH_COLOR;
            case FILLING -> FILLING_COLOR;
            case RECOVERED -> RECOVERED_COLOR;
        });
        embed.addProperty("timestamp", Instant.ofEpochMilli(millis).toString());
        JsonArray fields = new JsonArray();
        fields.add(DiscordPayload.field("Used", space.percentText() + "%, " + ByteSizes.format(space.freeBytes())
                + " of " + ByteSizes.format(space.totalBytes()) + " free"));
        alert.trend().ifPresent(trend -> fields.add(DiscordPayload.field("Trend", trend(trend))));
        fields.add(DiscordPayload.field("Database", storage + " (" + space.place() + ")"));
        fields.add(DiscordPayload.field("Told by", serverName));
        embed.add("fields", fields);
        return DiscordPayload.message(embed);
    }

    private static @NotNull String title(@NotNull DiskAlert alert) {
        return switch (alert.kind()) {
            case HIGH -> "The database's disk is " + alert.space().percentText() + "% full";
            case FILLING -> alert.trend().flatMap(DiskTrend::untilFull)
                    .map(time -> "The database's disk will be full in about " + Durations.format(time))
                    .orElse("The database's disk is filling up");
            case RECOVERED -> "The database's disk has space again";
        };
    }

    private static @NotNull String trend(@NotNull DiskTrend trend) {
        if (trend.bytesPerDay() <= 0) {
            return "not filling up";
        }
        return "+" + ByteSizes.format(trend.bytesPerDay()) + " a day" + trend.untilFull()
                .map(time -> ", full in about " + Durations.format(time)).orElse("");
    }
}
