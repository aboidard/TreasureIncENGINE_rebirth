package org.bogomips.treasureInc.engine.journal;

import com.fasterxml.jackson.databind.JsonNode;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;
import org.bogomips.treasureInc.engine.item.ItemInfo;
import org.bogomips.treasureInc.engine.item.ItemService;
import org.bogomips.treasureInc.engine.item.TreasureMaps;
import org.bogomips.treasureInc.engine.item.XpPotion;
import org.bogomips.treasureInc.engine.journal.JournalCatalog.Gift;
import org.bogomips.treasureInc.engine.journal.JournalCatalog.Journal;
import org.bogomips.treasureInc.engine.journal.JournalCatalog.Reward;
import org.bogomips.treasureInc.engine.journal.JournalCatalog.Step;
import org.bogomips.treasureInc.engine.messaging.Protocol;
import org.bogomips.treasureInc.engine.messaging.RequestHandler;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** Journal request types: validates params, calls {@link JournalService} and shapes the reply. */
@ApplicationScoped
class JournalEndpoints {

    private final JournalService journals;

    JournalEndpoints(JournalService journals) {
        this.journals = journals;
    }

    /** The journals of the player, with how far each step is: see {@link #toMap(Map)}. */
    @Produces
    RequestHandler getJournals() {
        return RequestHandler.of("getJournals", params -> {
            String publicKey = Protocol.publicKey(params);
            String privateKey = Protocol.text(params, "private_key");
            if (publicKey == null || privateKey == null) {
                return Uni.createFrom().item(Protocol.badRequest());
            }
            return journals.list(publicKey, privateKey).map(states -> states == null ? Protocol.unauthorized()
                    : Protocol.reply(200, "OK", toMap(states)));
        });
    }

    /**
     * Takes the reward of a "step" of a "journal", or that of its end (the id of the end is then the step). 404 when
     * there is no such step, 409 when it is not done or already claimed.
     */
    @Produces
    RequestHandler claimJournalStep() {
        return RequestHandler.of("claimJournalStep", this::claim);
    }

    /** Notes that the "journal" was shown to the player, for good. Answers like getJournals. */
    @Produces
    RequestHandler presentJournal() {
        return RequestHandler.of("presentJournal", params -> {
            String publicKey = Protocol.publicKey(params);
            String privateKey = Protocol.text(params, "private_key");
            String journal = Protocol.text(params, "journal");
            if (publicKey == null || privateKey == null || journal == null) {
                return Uni.createFrom().item(Protocol.badRequest());
            }
            return journals.present(publicKey, privateKey, journal).map(result -> switch (result.status()) {
                case UNAUTHORIZED -> Protocol.unauthorized();
                case OK -> Protocol.reply(200, "OK", toMap(result.states()));
                default -> Protocol.reply(404, "Journal not found");
            });
        });
    }

    private Uni<Object> claim(JsonNode params) {
        String publicKey = Protocol.publicKey(params);
        String privateKey = Protocol.text(params, "private_key");
        String journal = Protocol.text(params, "journal");
        String step = Protocol.text(params, "step");
        if (publicKey == null || privateKey == null || journal == null || step == null) {
            return Uni.createFrom().item(Protocol.badRequest());
        }
        return journals.claim(publicKey, privateKey, journal, step).map(result -> switch (result.status()) {
            case UNAUTHORIZED -> Protocol.unauthorized();
            case NOT_FOUND -> Protocol.reply(404, "Step not found");
            case NOT_COMPLETED -> Protocol.reply(409, "The step is not done");
            case ALREADY_CLAIMED -> Protocol.reply(409, "The step is already claimed");
            case OK -> {
                Map<String, Object> given = new LinkedHashMap<>();
                given.put("money", result.reward().money());
                given.put("gems", result.reward().gems());
                given.put("materials", result.reward().materials());
                given.put("items", result.items().stream().map(ItemInfo::toMap).toList());
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("journal", journal);
                payload.put("step", step);
                payload.put("money", result.money());
                payload.put("gems", result.gems());
                payload.put("materials", result.materials().toMap());
                payload.put("reward", given);
                payload.putAll(toMap(result.states()));
                yield Protocol.reply(200, "OK", payload);
            }
        });
    }

    /**
     * {"journals": [{"id", "presented", "finished", "completed", "total", "claimable", "chapters": [{"id", "steps":
     * [{"id", "goal", "progress", "completed", "claimed", "reward"}]}], "end": {"id", "completed", "claimed",
     * "reward"}}]}; a reward is {"money", "gems", "materials": {"ingot_1": 2}, "items": [{"kind", "rarity", "atLeast",
     * "graphics"}]}, the graphics null for an item drawn when it is given.
     */
    private Map<String, Object> toMap(Map<String, JournalState> states) {
        return Map.of("journals", journals.journals().stream()
                .map(journal -> toMap(journal, states.get(journal.id()))).toList());
    }

    private static Map<String, Object> toMap(Journal journal, JournalState state) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", journal.id());
        m.put("presented", state.presented());
        m.put("finished", state.isFinished(journal));
        m.put("completed", state.completed(journal));
        m.put("total", (int) journal.steps().count());
        m.put("claimable", state.claimable(journal));
        m.put("chapters", journal.chapters().stream().map(chapter -> {
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("id", chapter.id());
            c.put("steps", chapter.steps().stream().map(step -> toMap(step, state)).toList());
            return c;
        }).toList());
        Map<String, Object> end = new LinkedHashMap<>();
        end.put("id", journal.end());
        end.put("completed", state.isEndReached(journal));
        end.put("claimed", state.isFinished(journal));
        end.put("reward", toMap(journal.endReward()));
        m.put("end", end);
        return m;
    }

    private static Map<String, Object> toMap(Step step, JournalState state) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", step.id());
        m.put("goal", step.goal());
        m.put("progress", state.progress(step));
        m.put("completed", state.isCompleted(step));
        m.put("claimed", state.isClaimed(step.id()));
        m.put("reward", toMap(step.reward()));
        return m;
    }

    private static Map<String, Object> toMap(Reward reward) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("money", reward.money());
        m.put("gems", reward.gems());
        m.put("materials", reward.materials());
        m.put("items", reward.items().stream().map(JournalEndpoints::toMap).toList());
        return m;
    }

    private static Map<String, Object> toMap(Gift gift) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("kind", gift.kind().name().toLowerCase(Locale.ROOT));
        m.put("rarity", gift.rarity());
        m.put("atLeast", gift.atLeast());
        m.put("graphics", switch (gift.kind()) {
            case TREASURE_MAP -> TreasureMaps.graphics(gift.rarity());
            case XP_POTION -> XpPotion.GRAPHICS;
            case SHIELD -> ItemService.ORDINARY_SHIELD_GRAPHICS;
            case EQUIPMENT -> null;
        });
        return m;
    }
}
