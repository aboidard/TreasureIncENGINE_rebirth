package org.bogomips.treasureInc.engine.character;

import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.bogomips.treasureInc.engine.character.CharacterCatalog.Info;
import org.bogomips.treasureInc.engine.character.CharacterService.CharacterView;
import org.bogomips.treasureInc.engine.character.CrewStore.Crew;
import org.bogomips.treasureInc.engine.character.CrewStore.Summons;
import org.bogomips.treasureInc.engine.quest.QuestCatalog.Metric;
import org.bogomips.treasureInc.engine.quest.QuestTracker;
import org.bogomips.treasureInc.engine.user.UserService;
import org.bogomips.treasureInc.engine.user.UserService.Currency;
import org.bogomips.treasureInc.engine.user.UserService.SpendResult;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.random.RandomGenerator;

/**
 * Summons characters from a portal: the user pays the price of the portal, in gems or in gold, and each draw gives a
 * character of the portal, by the chance the portal gives it, without knowing which one beforehand. A character the
 * user does not have joins its crew; another one is a duplicate, which is only counted. Like every change of the
 * crew, it is made in Redis under the user's lock.
 * <p>
 * A portal may guarantee a character of a rank or better at the latest at some draw (see {@link Portal.Pity}), and each
 * draw may bring tokens, which {@link SummonService} exchanges for a character of one's choice. Both are written with the
 * characters drawn.
 * <p>
 * A portal paid in gems may also have a daily discount: one single draw a day, for each player, at a tenth of the price
 * (see {@link #recruitDiscounted}). Apart from its price, it is a draw like the others.
 * <p>
 * A duplicate of a character whose tiers are all reached gives tokens instead (see {@link ExtraDuplicates}).
 */
@ApplicationScoped
public class RecruitService {

    private final CrewStore crews;
    private final CharacterService characters;
    private final UserService users;
    private final UserService.Lock lock;
    private final int multi;
    private final RandomGenerator random;
    private final QuestTracker quests;
    private final Clock clock;

    /** @param zone the time zone whose midnight brings the daily discounts back, the same as the quests and the shop */
    @Inject
    public RecruitService(CrewStore crews, CharacterService characters, UserService users, UserService.Lock lock,
                          @ConfigProperty(name = "engine.recruitment.multi", defaultValue = "10") int multi,
                          QuestTracker quests,
                          @ConfigProperty(name = "engine.quests.zone", defaultValue = "Europe/Paris") String zone) {
        this(crews, characters, users, lock, multi, RandomGenerator.getDefault(), quests,
                Clock.system(ZoneId.of(zone)));
    }

    /** A recruitment that counts nothing for the quests. */
    RecruitService(CrewStore crews, CharacterService characters, UserService users, UserService.Lock lock,
                   int multi, RandomGenerator random) {
        this(crews, characters, users, lock, multi, random, QuestTracker.NONE);
    }

    RecruitService(CrewStore crews, CharacterService characters, UserService users, UserService.Lock lock,
                   int multi, RandomGenerator random, QuestTracker quests) {
        this(crews, characters, users, lock, multi, random, quests, Clock.systemUTC());
    }

    /** @param clock gives the time and the zone of the days */
    RecruitService(CrewStore crews, CharacterService characters, UserService users, UserService.Lock lock,
                   int multi, RandomGenerator random, QuestTracker quests, Clock clock) {
        if (multi < 2) {
            throw new IllegalArgumentException("engine.recruitment.multi is at least 2");
        }
        this.quests = quests;
        this.crews = crews;
        this.characters = characters;
        this.users = users;
        this.lock = lock;
        this.multi = multi;
        this.random = random;
        this.clock = clock;
    }

    /** How many draws the "several draws at once" request makes. */
    public int multi() {
        return multi;
    }

    /** A request draws either once or {@link #multi} times. */
    public boolean isValidCount(int count) {
        return count == 1 || count == multi;
    }

    /** Pays for {@code count} draws in the portal and adds the characters drawn to the crew of the user. */
    public Uni<Result> recruit(String publicKey, String privateKey, Portal portal, int count) {
        return recruit(publicKey, privateKey, portal, count, () -> { });
    }

    /** The same, running {@code paid} once the user is debited: what fails after that must not be paid again. */
    Uni<Result> recruit(String publicKey, String privateKey, Portal portal, int count, Runnable paid) {
        return lock.withLock(publicKey, () -> drawLocked(publicKey, privateKey, portal, count, paid, null));
    }

    /**
     * The draw of the daily discount of the portal. Emits null, and nothing is paid, when the portal has no discount or the
     * user already drew with it today; a user who cannot pay keeps its discount.
     */
    public Uni<Result> recruitDiscounted(String publicKey, String privateKey, Portal portal) {
        return lock.withLock(publicKey, () -> users.openSession(publicKey, privateKey).flatMap(user -> {
            if (user == null) {
                return Uni.createFrom().item(refused(SpendResult.Status.UNAUTHORIZED, portal.currency(), 0));
            }
            String today = LocalDate.now(clock).toString();
            return characters.crewLocked(publicKey).flatMap(crew -> portal.discountAvailable(crew.summons(), today)
                    ? drawLocked(publicKey, privateKey, portal.withPrice(portal.discountCost(), Currency.GEMS), 1,
                            () -> { }, today)
                    : Uni.createFrom().nullItem());
        }));
    }

    private static Result refused(SpendResult.Status status, Currency currency, int balance) {
        return new Result(status, List.of(), currency, balance, List.of(), 0, 0, 0, 0);
    }

    /** @param discountDay the day whose discount of the portal these draws use; null: none */
    private Uni<Result> drawLocked(String publicKey, String privateKey, Portal portal, int count, Runnable paid,
                                   String discountDay) {
        int price = Math.multiplyExact(portal.cost(), count);
        Currency currency = portal.currency();
        return users.spendLocked(publicKey, privateKey, currency, price).flatMap(spent -> {
            if (spent.status() != SpendResult.Status.OK) {
                return Uni.createFrom().item(refused(spent.status(), currency, spent.money()));
            }
            paid.run();
            return characters.crewLocked(publicKey).flatMap(crew -> {
                Crew updated = crew;
                Summons before = crew.summons();
                int pity = before.pity(portal.code());
                List<Draw> draws = new ArrayList<>();
                int converted = 0;
                for (int i = 0; i < count; i++) {
                    // >=: the threshold may have been lowered below what the player already drew
                    boolean guaranteed = portal.pity() != null && pity + 1 >= portal.pity().draws()
                            && portal.guaranteedWeight() > 0;
                    Info drawn = guaranteed ? portal.drawGuaranteed(random.nextInt(portal.guaranteedWeight()))
                            : draw(portal);
                    // lucky or guaranteed, it starts the count again
                    pity = portal.pity() == null ? pity : portal.pity().covers(drawn) ? 0 : pity + 1;
                    boolean isNew = !updated.owns(drawn.num());
                    // draw by draw: the one before may have reached the last tier
                    int duplicateTokens = characters.extras().tokens(drawn, updated);
                    updated = duplicateTokens > 0 ? updated : updated.withRecruit(drawn.num());
                    converted = Math.addExact(converted, duplicateTokens);
                    draws.add(new Draw(drawn, isNew, updated.copies(drawn.num()), guaranteed, duplicateTokens));
                }
                int earned = Math.multiplyExact(portal.tokens(), count);
                Summons after = before.withTokens(Math.addExact(before.tokens(), Math.addExact(earned, converted)));
                if (discountDay != null) {
                    after = after.withDiscount(portal.code(), discountDay);
                }
                // one entry for the characters, the guarantee, the tokens and the discount: never one without the others
                Crew saved = updated.withSummons(portal.pity() == null ? after : after.withPity(portal.code(), pity));
                int drawsSince = pity;
                int fromDuplicates = converted;
                return crews.save(publicKey, saved)
                        .flatMap(v -> users.markDirty(publicKey))
                        .flatMap(v -> quests.addLocked(publicKey, Map.of(Metric.RECRUITS, count)))
                        .flatMap(v -> characters.viewsLocked(publicKey, saved))
                        .map(views -> new Result(SpendResult.Status.OK, draws, currency, spent.money(),
                                views.characters(), saved.summons().tokens(), earned, fromDuplicates,
                                drawsSince));
            });
        });
    }

    /** One draw: any character of the portal, by its weight. */
    Info draw(Portal portal) {
        return portal.draw(random.nextInt(portal.totalWeight()));
    }

    // ---- values

    /**
     * A character drawn; copies is how many times the user has it so far, this draw included. guaranteed: the guarantee
     * of the portal gave it, not luck. duplicateTokens: what it gave because every tier was already reached, the copies
     * being then unchanged; 0 for a copy like the others.
     */
    public record Draw(Info character, boolean isNew, int copies, boolean guaranteed, int duplicateTokens) {

        /** The duplicates of the character so far: the copies beyond the first one. */
        public int duplicates() {
            return copies - 1;
        }

        /** The tiers this draw made the character reach (a bonus on its stats, a skill); usually none. */
        public List<CharacterCatalog.Tier> tiersReached() {
            // a converted duplicate leaves the copies on the last tier, which an earlier one reached
            return isNew || duplicateTokens > 0 ? List.of() : character.reachedAt(duplicates());
        }

        /** Whether this draw lit a star of the character. */
        public boolean starGained() {
            return !tiersReached().isEmpty() && character.starsAt().contains(duplicates());
        }
    }

    /**
     * balance is the balance afterwards of the currency the portal is paid with (unchanged unless OK). The draws are
     * in the order they were made, and the characters are every character of the user afterwards; both are empty
     * unless OK. tokens is the balance of tokens afterwards, tokensEarned what the portal
     * gives for these draws, duplicateTokens what those of them that were duplicates in excess became, pity how many
     * draws the user made in this portal since its last character of the guaranteed rank or better.
     */
    public record Result(SpendResult.Status status, List<Draw> draws, Currency currency, int balance,
                         List<CharacterView> characters, int tokens, int tokensEarned, int duplicateTokens,
                         int pity) {
    }
}
