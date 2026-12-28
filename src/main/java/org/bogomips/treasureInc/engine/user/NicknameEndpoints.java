package org.bogomips.treasureInc.engine.user;

import com.fasterxml.jackson.databind.JsonNode;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;
import org.bogomips.treasureInc.engine.messaging.Protocol;
import org.bogomips.treasureInc.engine.messaging.RequestHandler;

/** Another nickname: drawn first ({@code drawNickname}), then taken or not ({@code chooseNickname}). */
@ApplicationScoped
class NicknameEndpoints {

    private final NicknameService nicknames;

    NicknameEndpoints(NicknameService nicknames) {
        this.nicknames = nicknames;
    }

    /** 410 when the player has no change left; the nickname drawn before is given again until the player chooses. */
    @Produces
    RequestHandler drawNickname() {
        return RequestHandler.of("drawNickname", params -> {
            String publicKey = Protocol.publicKey(params);
            String privateKey = Protocol.text(params, "private_key");
            if (publicKey == null || privateKey == null) {
                return Uni.createFrom().item(Protocol.badRequest());
            }
            return nicknames.draw(publicKey, privateKey).map(result -> switch (result.status()) {
                case UNAUTHORIZED -> Protocol.unauthorized();
                case NONE_LEFT -> Protocol.reply(410, "No change left", result.nickname().toMap());
                case OK -> Protocol.reply(200, "OK", result.nickname().toMap());
            });
        });
    }

    /** "take": true for the nickname drawn, false to keep the one the player has. */
    @Produces
    RequestHandler chooseNickname() {
        return RequestHandler.of("chooseNickname", params -> {
            String publicKey = Protocol.publicKey(params);
            String privateKey = Protocol.text(params, "private_key");
            JsonNode take = params == null ? null : params.get("take");
            if (publicKey == null || privateKey == null || take == null || !take.isBoolean()) {
                return Uni.createFrom().item(Protocol.badRequest());
            }
            return nicknames.choose(publicKey, privateKey, take.asBoolean()).map(nickname -> nickname == null
                    ? Protocol.unauthorized() : Protocol.reply(200, "OK", nickname.toMap()));
        });
    }
}
