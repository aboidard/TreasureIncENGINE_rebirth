package org.bogomips.treasureInc.engine.user;

import com.fasterxml.jackson.databind.JsonNode;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Inject;
import org.bogomips.treasureInc.engine.boost.XpBoostService;
import org.bogomips.treasureInc.engine.material.MaterialStore;
import org.bogomips.treasureInc.engine.material.Materials;
import org.bogomips.treasureInc.engine.messaging.Protocol;
import org.bogomips.treasureInc.engine.messaging.RequestHandler;
import org.bogomips.treasureInc.engine.user.UserService.KeyGenerationException;

import org.jboss.logging.Logger;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** User request types: validates params, calls {@link UserService} and shapes the reply. */
@ApplicationScoped
class UserEndpoints {

    private static final Logger LOG = Logger.getLogger(UserEndpoints.class);

    private final UserService users;
    private final UserService.UnderWay expeditions;
    /** The experience bonus sent at login. */
    private final XpBoostService boosts;
    /** The ore and the plants sent at login; null in the tests that keep none. */
    @Inject
    MaterialStore materials;
    /** The nickname sent at login, drawn then for a player who has none; null in the tests that need none. */
    @Inject
    NicknameService nicknames;
    /** What the arena adds at login; null in the tests that need none. */
    @Inject
    UserService.AtLogin arena;

    @Inject
    UserEndpoints(UserService users, UserService.UnderWay expeditions, XpBoostService boosts) {
        this.users = users;
        this.expeditions = expeditions;
        this.boosts = boosts;
    }

    @Produces
    RequestHandler createUser() {
        return RequestHandler.of("createUser", this::create);
    }

    @Produces
    RequestHandler login() {
        return RequestHandler.of("login", this::login);
    }

    private Uni<Object> create(JsonNode params) {
        // The private key is returned once, at creation: it is not recoverable afterwards.
        return users.create()
                .flatMap(created -> nickname(created.user()).map(nickname -> {
                    Map<String, Object> shown = created.user().toMap(created.privateKey());
                    shown.putAll(nickname);
                    return Protocol.reply(201, "Created", Map.of("user", shown));
                }))
                .onFailure(KeyGenerationException.class)
                .recoverWithItem(e -> Protocol.reply(500, "Could not generate a unique key"));
    }

    private Uni<Object> login(JsonNode params) {
        String publicKey = Protocol.text(params, "user");
        String privateKey = Protocol.text(params, "private_key");
        if (publicKey == null || privateKey == null) {
            return Uni.createFrom().item(Protocol.badRequest());
        }
        return users.login(publicKey, privateKey).flatMap(user -> user == null
                ? Uni.createFrom().item(Protocol.unauthorized())
                : underWay(publicKey).flatMap(left -> materials(user).flatMap(owned -> nickname(user).flatMap(nickname -> arena(user).flatMap(arena -> boosts.current(publicKey).map(boost -> {
                    Map<String, Object> shown = user.toPublicMap();
                    shown.putAll(nickname);
                    shown.putAll(arena);
                    shown.put("expeditions", left);
                    shown.put("materials", owned.toMap());
                    Map<String, Object> payload = new LinkedHashMap<>();
                    payload.put("user", shown);
                    // the experience bonus under way, null without one: the client shows how long it still lasts
                    payload.put("xpBoost", boosts.toMap(boost));
                    return Protocol.reply(200, "OK", payload);
                }))))));
    }

    /** The nickname of the player; none when it cannot be read, which must not keep the player out. */
    private Uni<Map<String, Object>> nickname(UserInfo user) {
        return nicknames == null ? Uni.createFrom().item(Map.of())
                : Uni.createFrom().deferred(() -> nicknames.current(user.id())).map(NicknameService.Nickname::toMap)
                        .onFailure().recoverWithItem(e -> {
                            LOG.warnf("Nickname of %s not read: %s", user.publicKey(), e.getMessage());
                            return Map.of();
                        });
    }

    private Uni<Map<String, Object>> arena(UserInfo user) {
        return arena == null ? Uni.createFrom().item(Map.of()) : arena.onLogin(user);
    }

    /** The materials of the player; none when they cannot be read, which must not keep the player out. */
    private Uni<Materials> materials(UserInfo user) {
        return materials == null ? Uni.createFrom().item(Materials.NONE)
                : Uni.createFrom().deferred(() -> materials.current(user.publicKey(), user.id()))
                        .onFailure().recoverWithItem(e -> {
                            LOG.warnf("Materials of %s not read: %s", user.publicKey(), e.getMessage());
                            return Materials.NONE;
                        });
    }

    /** The expeditions left under way; none when they cannot be read, which must not keep the player out. */
    private Uni<List<Map<String, Object>>> underWay(String publicKey) {
        return Uni.createFrom().deferred(() -> expeditions.underWay(publicKey)).onFailure().recoverWithItem(e -> {
            LOG.warnf("Expeditions under way of %s not read: %s", publicKey, e.getMessage());
            return List.of();
        });
    }
}
