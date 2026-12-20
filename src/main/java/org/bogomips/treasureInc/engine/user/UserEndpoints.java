package org.bogomips.treasureInc.engine.user;

import com.fasterxml.jackson.databind.JsonNode;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Inject;
import org.bogomips.treasureInc.engine.boost.XpBoostService;
import org.bogomips.treasureInc.engine.messaging.Protocol;
import org.bogomips.treasureInc.engine.messaging.RequestHandler;
import org.bogomips.treasureInc.engine.user.UserService.KeyGenerationException;

import java.util.LinkedHashMap;
import java.util.Map;

/** User request types: validates params, calls {@link UserService} and shapes the reply. */
@ApplicationScoped
class UserEndpoints {

    private final UserService users;
    /** The experience bonus sent at login; null in the tests that leave it out. */
    private final XpBoostService boosts;

    UserEndpoints(UserService users) {
        this(users, null);
    }

    @Inject
    UserEndpoints(UserService users, XpBoostService boosts) {
        this.users = users;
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
                .map(created -> Protocol.reply(201, "Created", Map.of("user", created.user().toMap(created.privateKey()))))
                .onFailure(KeyGenerationException.class)
                .recoverWithItem(e -> Protocol.reply(500, "Could not generate a unique key"));
    }

    private Uni<Object> login(JsonNode params) {
        String publicKey = Protocol.text(params, "user");
        String privateKey = Protocol.text(params, "private_key");
        if (publicKey == null || privateKey == null) {
            return Uni.createFrom().item(Protocol.badRequest());
        }
        return users.login(publicKey, privateKey).flatMap(user -> {
            if (user == null) {
                return Uni.createFrom().item(Protocol.unauthorized());
            }
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("user", user.toPublicMap());
            if (boosts == null) {
                return Uni.createFrom().item(Protocol.reply(200, "OK", payload));
            }
            // the experience bonus under way, null without one: the client shows how long it still lasts
            return boosts.current(publicKey).map(boost -> {
                payload.put("xpBoost", boosts.toMap(boost));
                return Protocol.reply(200, "OK", payload);
            });
        });
    }
}
