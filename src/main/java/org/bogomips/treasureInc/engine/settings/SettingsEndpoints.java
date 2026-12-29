package org.bogomips.treasureInc.engine.settings;

import com.fasterxml.jackson.databind.JsonNode;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;
import org.bogomips.treasureInc.engine.messaging.Protocol;
import org.bogomips.treasureInc.engine.messaging.RequestHandler;
import org.bogomips.treasureInc.engine.settings.Settings.Maintenance;

/**
 * Administration request types of the settings, sent by Maestro straight on the Redis request channel (the API only
 * relays the request types of the game). They are served during a maintenance. Each one answers the settings:
 * {"maintenance": {"enabled", "active", "reason", "reasonEn", "reasonPt", "start", "end"}, "minClientVersion",
 * "testClientVersion", "updatedAt"}.
 */
@ApplicationScoped
class SettingsEndpoints {

    private final SettingsService settings;

    SettingsEndpoints(SettingsService settings) {
        this.settings = settings;
    }

    /** The settings, read again from Redis (or the database). */
    @Produces
    RequestHandler getSettings() {
        return RequestHandler.admin("getSettings", params -> settings.refresh().map(this::ok));
    }

    /**
     * params: {"enabled", "reason", "reasonEn", "reasonPt", "start", "end"}: switches the maintenance on or off; the
     * reason is
     * required to switch it on (reasonEn and reasonPt, its English and Portuguese texts, are optional), start and end
     * (ISO-8601) are optional. 400 with what is wrong.
     */
    @Produces
    RequestHandler setMaintenance() {
        return RequestHandler.admin("setMaintenance", params -> {
            Maintenance m;
            try {
                m = Maintenance.parse(params);
            } catch (IllegalArgumentException e) {
                return invalid(e.getMessage());
            }
            return settings.setMaintenance(m).map(this::ok);
        });
    }

    /** params: {"version"}: the oldest version of the Unity client that may log in ("0": any). */
    @Produces
    RequestHandler setMinClientVersion() {
        return RequestHandler.admin("setMinClientVersion", params -> {
            String version = Protocol.text(params, "version");
            if (version == null || !Settings.VERSION.matcher(version.strip()).matches()) {
                return invalid("version is numbers separated by dots, e.g. 0.22 or 1.4.2");
            }
            return settings.setMinClientVersion(version.strip()).map(this::ok);
        });
    }

    /**
     * params: {"version"}: the version of the Unity client under internal test, sent to the DEV server ("" or null: none).
     * It must be newer than the oldest version allowed: the players in production would otherwise be sent to DEV.
     */
    @Produces
    RequestHandler setTestClientVersion() {
        return RequestHandler.admin("setTestClientVersion", params -> {
            JsonNode node = params.get("version");
            if (node == null || (!node.isNull() && !node.isTextual())) {
                return invalid("version is required (empty: no version under test)");
            }
            String version = node.isNull() || node.asText().isBlank() ? null : node.asText().strip();
            if (version == null) {
                return settings.setTestClientVersion(null).map(this::ok);
            }
            if (!Settings.VERSION.matcher(version).matches()) {
                return invalid("version is numbers separated by dots, e.g. 0.22 or 1.4.2");
            }
            return settings.refresh().flatMap(s -> Settings.compareVersions(version, s.minClientVersion()) <= 0
                    ? invalid("version must be newer than the oldest version allowed (" + s.minClientVersion() + ")")
                    : settings.setTestClientVersion(version).map(this::ok));
        });
    }

    private Object ok(Settings s) {
        return Protocol.reply(200, "OK", s.toMap(settings.now()));
    }

    private static Uni<Object> invalid(String message) {
        return Uni.createFrom().item(Protocol.reply(400, "Bad Request: " + message));
    }
}
