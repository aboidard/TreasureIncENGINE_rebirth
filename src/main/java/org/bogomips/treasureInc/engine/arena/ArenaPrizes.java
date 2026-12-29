package org.bogomips.treasureInc.engine.arena;

import org.bogomips.treasureInc.engine.arena.ArenaStore.Parcel;
import org.bogomips.treasureInc.engine.arena.ArenaStore.Standing;
import org.bogomips.treasureInc.engine.gift.GiftService.Reward;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** What a week of the arena brings when it ends: the best prize a player reaches, and the chests it left closed. */
final class ArenaPrizes {

    private static final Locale PORTUGUESE = Locale.forLanguageTag("pt-BR");

    private final ArenaConfig config;

    ArenaPrizes(ArenaConfig config) {
        this.config = config;
    }

    /** @param percent null for the first one; places how many players get this prize or a better one */
    record Line(Integer percent, int places, ArenaConfig.Prize prize) {
    }

    /** The prizes with this many ranked players, from the best one. */
    List<Line> lines(int ranked) {
        ArenaConfig.Ranking rules = config.ranking();
        List<Line> lines = new ArrayList<>();
        lines.add(new Line(null, 1, ranked >= rules.minRankedForFirst() ? rules.first() : rules.firstOfFew()));
        // rounded up: 5 players for 10 % of 48
        rules.tops().forEach(top -> lines.add(new Line(top.percent(), (ranked * top.percent() + 99) / 100, top)));
        return lines;
    }

    /** The prize of a rank: the first one it reaches; null when it reaches none. */
    Line line(int rank, int ranked) {
        return lines(ranked).stream().filter(line -> rank <= line.places()).findFirst().orElse(null);
    }

    List<Parcel> parcels(LocalDate week, List<Standing> standings) {
        int ranked = (int) standings.stream().filter(s -> s.rank() != null).count();
        String fr = "semaine du " + week.format(DateTimeFormatter.ofPattern("d MMMM", Locale.FRENCH));
        String en = "week of " + week.format(DateTimeFormatter.ofPattern("MMMM d", Locale.ENGLISH));
        String pt = "semana de " + week.format(DateTimeFormatter.ofPattern("d 'de' MMMM", PORTUGUESE));
        List<Parcel> parcels = new ArrayList<>();
        for (Standing s : standings) {
            Line line = s.rank() == null ? null : line(s.rank(), ranked);
            if (line != null) {
                parcels.add(new Parcel(s.userId(), "Arène, " + fr + " : " + (s.rank() == 1 ? "1er" : s.rank() + "e")
                        + " sur " + ranked, "Arena, " + en + ": number " + s.rank() + " of " + ranked,
                        "Arena, " + pt + ": " + s.rank() + "º de " + ranked,
                        new Reward(0, line.prize().gems(), line.prize().items(), line.prize().rarity())));
            }
            for (int i = 0; i < config.chests().size(); i++) {
                ArenaConfig.Chest chest = config.chests().get(i);
                if (s.score().points() >= chest.points() && !s.score().opened(i)) {
                    parcels.add(new Parcel(s.userId(), "Arène, " + fr + " : coffre des " + chest.points() + " points",
                            "Arena, " + en + ": chest of the " + chest.points() + " points",
                            "Arena, " + pt + ": baú dos " + chest.points() + " pontos",
                            new Reward(0, 0, 1, chest.rarity())));
                }
            }
        }
        return parcels;
    }
}
