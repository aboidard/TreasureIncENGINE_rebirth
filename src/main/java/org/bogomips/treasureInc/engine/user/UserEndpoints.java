package org.bogomips.treasureInc.engine.user;

import com.fasterxml.jackson.databind.JsonNode;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;
import org.bogomips.treasureInc.engine.messaging.Protocol;
import org.bogomips.treasureInc.engine.messaging.RequestHandler;
import org.bogomips.treasureInc.engine.user.UserService.KeyGenerationException;

import org.jboss.logging.Logger;

import java.util.List;
import java.util.Map;

/** User request types: validates params, calls {@link UserService} and shapes the reply. */
@ApplicationScoped
class UserEndpoints {

    private static final Logger LOG = Logger.getLogger(UserEndpoints.class);

    private final UserService users;
    private final UserService.UnderWay expeditions;

    UserEndpoints(UserService users, UserService.UnderWay expeditions) {
        this.users = users;
        this.expeditions = expeditions;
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
        return users.login(publicKey, privateKey).flatMap(user -> user == null
                ? Uni.createFrom().item(Protocol.unauthorized())
                : underWay(publicKey).map(left -> {
                    Map<String, Object> shown = user.toPublicMap();
                    shown.put("expeditions", left);
                    return Protocol.reply(200, "OK", Map.of("user", shown));
                }));
    }

    /** The expeditions left under way; none when they cannot be read, which must not keep the player out. */
    private Uni<List<Map<String, Object>>> underWay(String publicKey) {
        return Uni.createFrom().deferred(() -> expeditions.underWay(publicKey)).onFailure().recoverWithItem(e -> {
            LOG.warnf("Expeditions under way of %s not read: %s", publicKey, e.getMessage());
            return List.of();
        });
    }
}
