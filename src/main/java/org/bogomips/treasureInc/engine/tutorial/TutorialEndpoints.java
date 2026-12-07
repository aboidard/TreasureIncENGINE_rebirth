package org.bogomips.treasureInc.engine.tutorial;

import com.fasterxml.jackson.databind.JsonNode;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;
import org.bogomips.treasureInc.engine.messaging.Protocol;
import org.bogomips.treasureInc.engine.messaging.RequestHandler;
import org.bogomips.treasureInc.engine.user.UserInfo;
import org.bogomips.treasureInc.engine.user.UserService;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;

/**
 * Tutorial request types: the step a player reached, and the step it moves to. The expedition and the summon of the
 * tutorial are requests of their own domain (startTutorialExpedition, tutorialRecruit).
 */
@ApplicationScoped
class TutorialEndpoints {

    private final TutorialService tutorials;
    private final UserService users;

    TutorialEndpoints(TutorialService tutorials, UserService users) {
        this.tutorials = tutorials;
        this.users = users;
    }

    /**
     * params: {user, private_key}: {step, done, character, floors, recruitCost}: the step reached (see
     * {@link Tutorial}), the character and the floors of its expedition, the price in gold of its summon.
     */
    @Produces
    RequestHandler getTutorial() {
        return RequestHandler.of("getTutorial", params -> authenticated(params, user -> tutorials.step(user.id())
                .map(TutorialEndpoints::reply)));
    }

    /**
     * params: {user, private_key, step}: moves the player to this step; a step behind the one reached changes
     * nothing. The reply is that of getTutorial, with the step reached afterwards.
     */
    @Produces
    RequestHandler setTutorialStep() {
        return RequestHandler.of("setTutorialStep", params -> {
            Integer step = params == null || !params.hasNonNull("step") ? null : Protocol.integer(params, "step", 0);
            if (step == null || !Tutorial.isStep(step)) {
                return Uni.createFrom().item(Protocol.badRequest());
            }
            return authenticated(params, user -> tutorials.advance(user.id(), step)
                    .flatMap(moved -> tutorials.step(user.id()))
                    .map(TutorialEndpoints::reply));
        });
    }

    private Uni<Object> authenticated(JsonNode params, Function<UserInfo, Uni<Object>> action) {
        String publicKey = Protocol.publicKey(params);
        String privateKey = Protocol.text(params, "private_key");
        if (publicKey == null || privateKey == null) {
            return Uni.createFrom().item(Protocol.badRequest());
        }
        return users.authenticate(publicKey, privateKey).flatMap(user -> user == null
                ? Uni.createFrom().item(Protocol.unauthorized())
                : action.apply(user));
    }

    private static Object reply(int step) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("step", step);
        payload.put("done", step >= Tutorial.DONE);
        payload.put("character", Tutorial.CHARACTER);
        payload.put("floors", Tutorial.FLOORS);
        payload.put("recruitCost", Tutorial.recruitCost());
        return Protocol.reply(200, "OK", payload);
    }
}
