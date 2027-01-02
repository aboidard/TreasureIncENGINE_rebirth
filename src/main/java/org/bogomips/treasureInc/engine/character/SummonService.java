package org.bogomips.treasureInc.engine.character;

import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.bogomips.treasureInc.engine.character.CharacterCatalog.Info;
import org.bogomips.treasureInc.engine.character.CharacterCatalog.Rank;
import org.bogomips.treasureInc.engine.character.CharacterService.CharacterView;
import org.bogomips.treasureInc.engine.character.CrewStore.Crew;
import org.bogomips.treasureInc.engine.character.CrewStore.Summons;
import org.bogomips.treasureInc.engine.character.RecruitService.Draw;
import org.bogomips.treasureInc.engine.user.UserService;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

/**
 * The tokens the draws bring (see {@link RecruitService}) and what they buy: a character of one's choice, among those of
 * the open portals. Another copy of a character the user has is a duplicate like the others. An exchange is not a draw:
 * it changes no guarantee and counts for no quest. It is made in Redis under the user's lock, the character and the
 * tokens in one write.
 */
@ApplicationScoped
public class SummonService {

    private final CrewStore crews;
    private final CharacterService characters;
    private final UserService users;
    private final UserService.Lock lock;
    private final PortalService portals;
    private final SummonConfig config;
    private final Clock clock;

    @Inject
    public SummonService(CrewStore crews, CharacterService characters, UserService users, UserService.Lock lock,
                         PortalService portals, SummonConfig config,
                         @ConfigProperty(name = "engine.quests.zone", defaultValue = "Europe/Paris") String zone) {
        this(crews, characters, users, lock, portals, config, Clock.system(ZoneId.of(zone)));
    }

    /** @param clock gives the time and the zone of the days of the discounts */
    SummonService(CrewStore crews, CharacterService characters, UserService users, UserService.Lock lock,
                  PortalService portals, SummonConfig config, Clock clock) {
        config.prices().forEach((rank, price) -> {
            if (Rank.of(rank) == null || price == null || price < 1) {
                throw new IllegalArgumentException("engine.summons.prices: " + rank + " = " + price);
            }
        });
        this.crews = crews;
        this.characters = characters;
        this.users = users;
        this.lock = lock;
        this.portals = portals;
        this.config = config;
        this.clock = clock;
    }

    /** The tokens, the guarantees and what the user may buy; null on bad credentials. */
    public Uni<View> view(String publicKey, String privateKey) {
        return lock.withLock(publicKey, () -> users.openSession(publicKey, privateKey).flatMap(user -> user == null
                ? Uni.createFrom().nullItem()
                : characters.crewLocked(publicKey).map(this::view)));
    }

    /** The player read what its old duplicates brought: not told any more. False on bad credentials. */
    public Uni<Boolean> conversionSeen(String publicKey, String privateKey) {
        return lock.withLock(publicKey, () -> users.openSession(publicKey, privateKey).flatMap(user -> user == null
                ? Uni.createFrom().item(false)
                : characters.crewLocked(publicKey).flatMap(crew -> crew.summons().convertedTokens() == 0
                        ? Uni.createFrom().item(true)
                        : crews.save(publicKey, crew.withSummons(crew.summons().withConversion(
                                        crew.summons().converted(), 0)))
                                .flatMap(v -> users.markDirty(publicKey)).replaceWith(true))));
    }

    /**
     * Buys one copy of a character.
     *
     * @param copies how many the user has as far as the client knows: STALE when it is not so any more, so that an
     *               order sent twice is paid once
     */
    public Uni<Exchange> exchange(String publicKey, String privateKey, int num, int copies) {
        return lock.withLock(publicKey, () -> users.openSession(publicKey, privateKey).flatMap(user -> {
            if (user == null) {
                return Uni.createFrom().item(Exchange.refused(Status.UNAUTHORIZED, null, 0));
            }
            return characters.crewLocked(publicKey).flatMap(crew -> {
                View view = view(crew);
                Offer offer = view.offers().stream().filter(o -> o.character().num() == num).findFirst().orElse(null);
                if (offer == null) {
                    return Uni.createFrom().item(Exchange.refused(Status.NOT_FOUND, view, 0));
                }
                Status refusal = offer.copies() != copies ? Status.STALE
                        : offer.complete() ? Status.COMPLETE
                        : view.summons().tokens() < offer.price() ? Status.NOT_ENOUGH_TOKENS : null;
                if (refusal != null) {
                    return Uni.createFrom().item(Exchange.refused(refusal, view, offer.price()));
                }
                Crew bought = crew.withRecruit(num)
                        .withSummons(view.summons().withTokens(view.summons().tokens() - offer.price()));
                Draw draw = new Draw(offer.character(), copies == 0, bought.copies(num), false, 0);
                return crews.save(publicKey, bought)
                        .flatMap(v -> users.markDirty(publicKey))
                        .flatMap(v -> characters.viewsLocked(publicKey, bought))
                        .map(views -> new Exchange(Status.OK, view(bought), offer.price(), draw, views.characters()));
            });
        }));
    }

    private View view(Crew crew) {
        Instant now = clock.instant();
        List<Offer> offers = portals.open().stream()
                .flatMap(p -> p.characters().stream())
                // in several portals, one that lets it be exchanged is enough
                .filter(e -> e.exchangeable(now))
                .map(Portal.Entry::num).distinct().sorted()
                .map(CharacterCatalog::get)
                .filter(c -> config.prices().containsKey(c.rank().name()))
                .map(c -> new Offer(c, config.prices().get(c.rank().name()), crew.copies(c.num())))
                .toList();
        String today = LocalDate.now(clock).toString();
        List<String> discounts = portals.open().stream().filter(p -> p.discountAvailable(crew.summons(), today))
                .map(Portal::code).toList();
        return new View(crew.summons(), offers, discounts);
    }

    // ---- values

    /** A character to buy, and how many times the user has it. */
    public record Offer(Info character, int price, int copies) {

        /** The copies that reach the last tier of its duplicates: one more would bring nothing. */
        public int maxCopies() {
            return character.maxCopies();
        }

        public boolean complete() {
            return copies >= maxCopies();
        }
    }

    /** discounts: the open portals whose daily discount the user did not use yet. */
    public record View(Summons summons, List<Offer> offers, List<String> discounts) {
    }

    /** STALE: the user does not have that many copies; COMPLETE: every tier of the duplicates is reached. */
    public enum Status { OK, UNAUTHORIZED, NOT_FOUND, STALE, COMPLETE, NOT_ENOUGH_TOKENS }

    /**
     * view is the tokens and the offers afterwards (null on bad credentials); draw is the copy bought and characters
     * every character of the user afterwards, null and empty unless OK.
     */
    public record Exchange(Status status, View view, int price, Draw draw, List<CharacterView> characters) {

        static Exchange refused(Status status, View view, int price) {
            return new Exchange(status, view, price, null, List.of());
        }
    }
}
