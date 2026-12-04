package org.bogomips.treasureInc.engine.character;

import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;
import org.bogomips.treasureInc.engine.character.CharacterCatalog.Info;
import org.bogomips.treasureInc.engine.character.CharacterCatalog.Rank;
import org.bogomips.treasureInc.engine.item.Equipment.Skill;
import org.bogomips.treasureInc.engine.messaging.Protocol;
import org.bogomips.treasureInc.engine.messaging.RequestHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Administration request types of the characters of the game, sent by Maestro straight on the Redis request channel.
 */
@ApplicationScoped
class CharacterTemplateEndpoints {

    private final CharacterTemplateService characters;

    CharacterTemplateEndpoints(CharacterTemplateService characters) {
        this.characters = characters;
    }

    /**
     * Every character of the game, read again from the database, and what the administration needs to edit them:
     * {characters: [{num, name, rank, sprite, stats, skills, tiers}], skills: [{id, type (active or passive)}],
     * ranks: [{rank, pointsPerLevel, tiers: the tiers a character of this rank gets by default, a skill to choose
     * where skill is null}], levels: {min, max}}.
     */
    @Produces
    RequestHandler listGameCharacters() {
        return RequestHandler.admin("listGameCharacters", params -> characters.reload().map(list -> {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("characters", list.stream().map(Info::toMap).toList());
            payload.put("skills", Arrays.stream(Skill.values()).filter(CharacterCatalog::isCharacterSkill)
                    .map(s -> Map.of("id", s.id(), "type", s.type().name().toLowerCase())).toList());
            payload.put("ranks", ranks());
            payload.put("levels", Map.of("min", Leveling.MIN_LEVEL, "max", Leveling.MAX_LEVEL));
            return Protocol.reply(200, "OK", payload);
        }));
    }

    /**
     * params: a character (see {@link CharacterCatalog#parse}): replaces the character of its number. 400 if wrong,
     * 404 when no character has this number (the administration adds none).
     */
    @Produces
    RequestHandler saveGameCharacter() {
        return RequestHandler.admin("saveGameCharacter", params -> {
            Info character;
            try {
                character = CharacterCatalog.parse(params);
            } catch (IllegalArgumentException e) {
                return Uni.createFrom().item(Protocol.reply(400, "Bad Request: " + e.getMessage()));
            }
            return characters.save(character).map(saved -> saved == null
                    ? Protocol.reply(404, "Character not found")
                    : Protocol.reply(200, "OK", saved.toMap()));
        });
    }

    /** From the strongest rank to the weakest. */
    private static List<Map<String, Object>> ranks() {
        List<Map<String, Object>> ranks = new ArrayList<>();
        for (int i = Rank.values().length - 1; i >= 0; i--) {
            Rank rank = Rank.values()[i];
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("rank", rank.name());
            m.put("pointsPerLevel", Leveling.pointsPerLevel(rank));
            m.put("tiers", CharacterCatalog.rankTiers(rank));
            ranks.add(m);
        }
        return ranks;
    }
}
