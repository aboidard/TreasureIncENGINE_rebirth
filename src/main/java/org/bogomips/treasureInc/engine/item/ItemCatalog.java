package org.bogomips.treasureInc.engine.item;

import java.text.Normalizer;
import java.time.Instant;
import org.bogomips.treasureInc.engine.item.Equipment.Kind;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.random.RandomGenerator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Creates random items from the item text catalogues and the rarity table.
 * An item keeps no text: its name is the key of a noun and of an adjective, its description the key of its
 * index in the rarity's list ("item.desc.common.3"), all keys of the client's strings.csv (see {@link ItemInfo}).
 * The lists hold the French of the catalogue, from which the client's tools write strings.csv: only ever append
 * to them, an index is stored. The database keeps only this index (see {@link #storedDescription}).
 */
class ItemCatalog {

    /** The level of the items generated, unless the caller asks for another (a raid, say). */
    static final int DEFAULT_LEVEL = ItemInfo.DEFAULT_LEVEL;

    public enum Rarity {
        COMMON("common", 1),
        UNCOMMON("uncommon", 2),
        RARE("rare", 5),
        EPIC("epic", 20),
        LEGENDARY("legendary", 100);

        private final String value;
        private final int coef;

        Rarity(String value, int coef) {
            this.value = value;
            this.coef = coef;
        }

        public String value() {
            return value;
        }

        public int coef() {
            return coef;
        }

        /** @param roll a number in 1..1000 */
        public static Rarity fromRoll(int roll) {
            if (roll <= 650) return COMMON;
            if (roll <= 850) return UNCOMMON;
            if (roll <= 990) return RARE;
            if (roll <= 999) return EPIC;
            return LEGENDARY;
        }

        /**
         * @param roll    a number in 1..1000
         * @param weights the chances of each rarity in per mille, from common to legendary, adding up to 1000
         */
        public static Rarity fromRoll(int roll, List<Integer> weights) {
            int threshold = 0;
            for (int i = 0; i < weights.size() && i < values().length; i++) {
                threshold += weights.get(i);
                if (roll <= threshold) return values()[i];
            }
            return values()[values().length - 1];
        }

        /** Unknown or null values fall back to COMMON, like the original generator. */
        public static Rarity fromValue(String value) {
            for (Rarity r : values()) {
                if (r.value.equalsIgnoreCase(value)) {
                    return r;
                }
            }
            return COMMON;
        }
    }

    private static final String FEMININE = "F";

    private static final List<String> COMMON_ITEM = List.of(
            "babiole,F,la", "breloque,F,la", "bibelot,M,le", "broutille,F,la", "bijou,M,le", "porte-bonheur,M,le",
            "bricole,F,la", "bronze,M,le", "curiosité,F,la", "étrangeté,F,l'", "ornement,M,l'", "bizarrerie,F,l'",
            "décoration,F,la");

    private static final List<String> RARE_ITEM = List.of(
            "bijou,M,le", "porte-bonheur,M,le", "bronze,M,le", "ornement,M,l'", "décoration,F,la",
            "chef-d'oeuvre,M,le");

    private static final List<String> COMMON_ADJECTIVE = List.of(
            "insignifiant,insignifiante", "inintéressant,inintéressante", "terne", "fade", "livide", "quelconque",
            "usé,usée", "grisâtre", "délavé,délavée", "banal,banale", "ordinaire", "courant,courante",
            "habituel,habituelle");

    private static final List<String> UNCOMMON_ADJECTIVE = List.of(
            "original,originale", "étonnant,étonnante", "étrange", "atypique", "inhabituel,inhabituelle",
            "singulier,singulière", "anormal,anormale", "inusuel,inusuelle", "insolite");

    private static final List<String> RARE_ADJECTIVE = List.of(
            "intéressant,intéressante", "brillant,brillante", "admirable", "précieux,précieuse", "remarquable",
            "surprenant,surprenante", "rare", "rarissime");

    private static final List<String> EPIC_ADJECTIVE = List.of(
            "incroyable", "étincelant,étincelante", "exceptionnel,exceptionnelle", "spectaculaire", "d'exception",
            "sans pareil,sans pareille", "parfait,parfaite", "sensationnel,sensationnelle",
            "prodigieux,prodigieuse", "parfait,parfaite");

    private static final List<String> LEGENDARY_ADJECTIVE = List.of(
            "légendaire", "fabuleux,fabuleuse", "mithique", "fantastique", "transcendant,transcendante");

    private static final List<String> UNCOMMON_DESCRIPTION = List.of(
            "C'est un objet qui sort de l'ordinaire.",
            "Il attire l'attention par sa singularité.",
            "On ne voit pas souvent ce genre d'objet.",
            "Il a quelque chose de spécial.",
            "Pas commun, mais pas extraordinaire non plus.",
            "Mon beau-frère jure qu'il en a vu un pareil, mais il dit ça de tout.",
            "Il fait un petit bruit de hamster quand on le secoue.",
            "Ni bon, ni mauvais : juste suspect.");

    private static final List<String> RARE_DESCRIPTION = List.of(
            "Un objet rare et précieux.",
            "Il se distingue par sa qualité exceptionnelle.",
            "Peu d'exemplaires existent dans le monde.",
            "Il est recherché par les collectionneurs.",
            "Sa rareté en fait un objet de valeur.",
            "Un expert l'a regardé longuement avant de dire « hmm ».",
            "Il brille tellement que les pies font la queue devant ma fenêtre.",
            "Certifié authentique par un monsieur très sûr de lui.");

    private static final List<String> EPIC_DESCRIPTION = List.of(
            "Un objet épique digne des légendes.",
            "Il possède des caractéristiques hors du commun.",
            "Sa puissance est reconnue par tous.",
            "Il est au centre de nombreuses histoires.",
            "C'est une de mes plus belle pièce...",
            "Incroyable, mais vrai !",
            "J'ai dépeché un de mes meilleurs hommes pour aller chercher ça !",
            "Un véritable chef-d'œuvre.",
            "Les dragons eux-mêmes demandent à le voir en vitrine.",
            "Il a survécu à trois déménagements et une belle-mère.",
            "Si vous l'astiquez, une petite musique d'ascenseur épique se déclenche.");

    private static final List<String> LEGENDARY_DESCRIPTION = List.of(
            "Un objet légendaire, unique en son genre.",
            "Il est entouré de mystère et de fascination.",
            "Sa renommée dépasse les frontières.",
            "Il est convoité par les plus grands aventuriers.",
            "Sa place est dans un musée !",
            "Un certain professeur Johanes l'a cherché toute sa vie.",
            "Nulle part dans le monde on ne trouve de tel objet.",
            "Un trésor inestimable.",
            "Les bardes ont renoncé à rimer avec son nom.",
            "Il a été signé par Dieu, enfin je crois, l'écriture est illisible.",
            "On raconte qu'il fait automatiquement gagner aux jeux de société. On raconte.");

    private static final List<String> COMMON_DESCRIPTION = List.of(
            "Objet bien mais pas top, il aurait été inventé il y a longtemps avant JC.",
            "Mais qu'est ce que c'est que cette matière ? mais c'est... c'est...",
            "De fabrication artisanale, il a été réalisé grace à un mouvement manuel rotatif en s'aidant de la région axillaire.",
            "Mais commençons par le début, qu'est-ce qu'un pont suspendu ?",
            "C'est un objet qui a été fabriqué par un artisan, et qui a été utilisé par un artisan.",
            "Bon sang mais c'est bien sûr !",
            "2,21 gigawatts !",
            "Il y a une etiquette : 'Made in Mordak'",
            "Il y a une inscription : 'frottez moi'",
            "Il y a une inscription : 'mangez moi'",
            "Il y a une inscription : 'Lavage à la main uniquement'",
            "Il y a une inscription : 'ne pas mettre au micro-ondes'",
            "Il y a une inscription : 'ne pas mettre au four'",
            "Il y a une inscription : 'ne pas mettre au lave-vaisselle'",
            "Il y a une inscription : 'lavage 40 degrés maximum'",
            "J'ai trouvé ça dans un grenier, je ne sais pas ce que c'est...",
            "J'ai dépensé 1000 euros pour ça, c'est une arnaque !",
            "J'ai dépensé sans compter !",
            "On en aprend pas plus sur le lore avec cette description, on est pas dans dans Dark Souls !",
            "Semble onereux, mais en réalité très bon marché.",
            "Il y a une inscription : 'ne pas mettre au congélateur'",
            "Il y a une inscription : 'ne pas mettre au réfrigérateur'",
            "Ma grand-mère m'a donné ça, elle l'a trouvé dans un grenier.",
            "Mon grand-père en utilisait pour faire des crêpes.",
            "Utilisé par les plus grands chefs.",
            "Utile dans certaines situations.",
            "Parfaitement incassable regardez ! *crush* *crush* *crush*",
            "D'une solidité à toute épreuve.",
            "Incroyable, mais vrai !",
            "Incroyablement léger.",
            "Incroyablement lourd.",
            "Il y une étiquette sur laquelle on trouve un lien vers un site de vente en ligne.",
            "Avez-vous projeté de mettre du gameplay dans ce jeu ?",
            "Je vais vous faire une offre que vous ne pourrez refuser.",
            "Vous avez de la chance, c'est la dernière pièce de ce type.",
            "Un objet de collection.",
            "Elle se hâte trop, Burrhus, de triompher : J'embrasse mon rival, mais c'est pour l'étouffer.",
            "Il faut cultiver son jardin.",
            "Mais qu'est-ce que c'est que ça ?",
            "Ceci est absolument inutile.",
            "Je ne sais pas pourquoi j'ai acheté ça.",
            "Est-ce que quelqu'un peut m'expliquer à quoi ça sert ?",
            "Je parie que ça ne sert à rien.",
            "C'est juste pour le style.",
            "Ça pourrait être utile un jour, peut-être.",
            "Il y a une inscription : 'ne pas donner à manger après minuit'",
            "Il y a une inscription : 'garder hors de portée des enfants et des huissiers'",
            "Ça sent le fond de tiroir et la nostalgie.",
            "Mon chat l'a renversé de la table trois fois, donc il est solide.",
            "Il y a un post-it : 'à jeter, mais pas tout de suite'.",
            "Garanti 2 ans, mais le magasin a fermé il y a 10 ans.",
            "Il manque la notice. Et le reste, aussi.");

    private final RandomGenerator random;
    private final int graphicsCount;
    private final double equipableChance;
    private final Map<Kind, List<Integer>> equipmentSprites;
    private final List<Kind> equipmentKinds;

    /**
     * @param graphicsCount   number of item sprites in the client; generated graphics ids are in [0, graphicsCount)
     * @param equipableChance chance, in percent, that a generated item is an equipment
     */
    ItemCatalog(RandomGenerator random, int graphicsCount, double equipableChance) {
        if (graphicsCount < 1) {
            throw new IllegalArgumentException("graphicsCount must be at least 1, got " + graphicsCount);
        }
        if (equipableChance < 0 || equipableChance > 100) {
            throw new IllegalArgumentException("equipableChance must be in 0..100, got " + equipableChance);
        }
        this.random = random;
        this.graphicsCount = graphicsCount;
        this.equipableChance = equipableChance;
        this.equipmentSprites = Equipment.sprites(graphicsCount);
        this.equipmentKinds = List.copyOf(equipmentSprites.keySet());
    }

    /**
     * An equipment (see {@link Equipment}) gets the name and one of the sprites of its kind, and its stats;
     * any other item has no stats and any sprite of the sheet.
     */
    public ItemInfo generate(int id) {
        return generate(id, Rarity.fromRoll(random.nextInt(1000) + 1));
    }

    /** Like {@link #generate(int)}, the rarity being drawn from these chances (see {@link Rarity#fromRoll(int, List)}). */
    public ItemInfo generate(int id, List<Integer> rarityWeights) {
        return generate(id, Rarity.fromRoll(random.nextInt(1000) + 1, rarityWeights));
    }

    /**
     * An item of at least this rarity: the rarity is drawn from these chances (per mille, from common to legendary)
     * left to the rarities from this one up; the rarity itself when they leave it no chance.
     */
    public ItemInfo generateAtLeast(int id, List<Integer> rarityWeights, Rarity min) {
        return generate(id, rarityAtLeast(rarityWeights, min, random.nextInt(1000) + 1));
    }

    /**
     * The rarity of an item of at least {@code min}: the chances of the rarities below it are given to the others, in
     * proportion to their own.
     *
     * @param roll a number in 1..1000
     */
    static Rarity rarityAtLeast(List<Integer> rarityWeights, Rarity min, int roll) {
        Rarity[] all = Rarity.values();
        long total = 0;
        for (int i = min.ordinal(); i < all.length && i < rarityWeights.size(); i++) {
            total += Math.max(0, rarityWeights.get(i));
        }
        if (total <= 0) {
            return min;
        }
        long threshold = 0;
        for (int i = min.ordinal(); i < all.length && i < rarityWeights.size(); i++) {
            threshold += Math.max(0, rarityWeights.get(i));
            if (roll * total <= threshold * 1000) {
                return all[i];
            }
        }
        return all[Math.min(all.length, rarityWeights.size()) - 1];
    }

    /** An item of this rarity, otherwise made like {@link #generate(int)}. */
    public ItemInfo generate(int id, Rarity rarity) {
        return generate(id, rarity, DEFAULT_LEVEL);
    }

    /** An item of this rarity and level: the stats of an equipment are those of the level (see ItemStatsTable). */
    public ItemInfo generate(int id, Rarity rarity, int level) {
        int price = price(rarity);
        if (equipmentKinds.isEmpty() || random.nextDouble() * 100 >= equipableChance) {
            String now = Instant.now().toString();
            // the sprites after those of the sheet are skins of equipment
            int sprite = random.nextInt(Math.min(graphicsCount, Equipment.SHEET_SPRITES));
            String[] name = itemName(nouns(rarity), rarity, random);
            return new ItemInfo(id, name[0], name[1], randomDescription(rarity, random), sprite, price,
                    rarity.value(), now, now, null, level);
        }
        return equipment(id, rarity, price, level);
    }

    /** An equipment of this rarity, whatever the chance of one: what the shop sells. */
    public ItemInfo generateEquipment(int id, Rarity rarity) {
        return generateEquipment(id, rarity, DEFAULT_LEVEL);
    }

    /** An equipment of this rarity and level. */
    public ItemInfo generateEquipment(int id, Rarity rarity, int level) {
        if (equipmentKinds.isEmpty()) {
            throw new IllegalStateException("the client has no sprite of equipment: see engine.items.graphics-count");
        }
        return equipment(id, rarity, price(rarity), level);
    }

    /** An item named and drawn like an equipment of this kind, but without stats: what the forge makes one of. */
    ItemInfo ordinary(int id, Rarity rarity, Kind kind, int graphics) {
        String now = Instant.now().toString();
        String[] name = itemName(kind.nouns, rarity, random);
        return new ItemInfo(id, name[0], name[1], randomDescription(rarity, random), graphics, price(rarity),
                rarity.value(), now, now, null, DEFAULT_LEVEL);
    }

    private int price(Rarity rarity) {
        return (random.nextInt(1000) + 1000) * rarity.coef();
    }

    private ItemInfo equipment(int id, Rarity rarity, int price, int level) {
        String now = Instant.now().toString();
        Kind kind = equipmentKinds.get(random.nextInt(equipmentKinds.size()));
        List<Integer> sprites = equipmentSprites.get(kind);
        String[] name = itemName(kind.nouns, rarity, random);
        return new ItemInfo(id, name[0], name[1], randomDescription(rarity, random),
                sprites.get(random.nextInt(sprites.size())), price, rarity.value(), now, now,
                Equipment.randomStats(kind, rarity, level, random), level);
    }

    /**
     * An ordinary item made an equipment by the forge: the kind its icon shows (see {@link Equipment#forgeable}),
     * it keeps its sprite, gets random stats of its rarity, like a generated equipment, and keeps its id, its rarity,
     * its price, its description and its creation date. A sprite of a kind gets a name of that kind; a lookalike
     * keeps its name. An icon that shows no equipment cannot be forged.
     *
     * @throws IllegalArgumentException when the icon of the item shows no equipment
     */
    public ItemInfo forge(ItemInfo item) {
        Equipment.Forgeable forgeable = Equipment.forgeable(item.graphics());
        if (forgeable == null) {
            throw new IllegalArgumentException("the icon " + item.graphics() + " shows no equipment: it cannot be forged");
        }
        Rarity rarity = Rarity.fromValue(item.rarity());
        Kind kind = forgeable.kind();
        String[] name = kind.graphics.contains(item.graphics())
                ? itemName(forgeable.nouns(), rarity, random)
                : new String[] {item.name(), item.adjective()};
        return new ItemInfo(item.id(), name[0], name[1], item.description(),
                item.graphics(), item.price(), item.rarity(), item.createdAt(), Instant.now().toString(),
                Equipment.randomStats(kind, rarity, item.level(), random), item.level());
    }

    /**
     * An item whose texts are keys: this one when they already are. An item drawn before the texts became keys (the
     * chest of an expedition sent by an older engine, still in Redis) gets a new name and a new description of its
     * rarity, and of its kind for an equipment; everything else is kept. The old texts are not read: nothing here
     * depends on how they were written, and the player never saw them, its chest not being open.
     */
    ItemInfo withKeys(ItemInfo item) {
        if (isKey(item.name()) && isKey(item.description())) {
            return item;
        }
        Rarity rarity = Rarity.fromValue(item.rarity());
        Integer slot = Equipment.slot(item.stats());
        List<String> nouns = equipmentKinds.stream()
                .filter(kind -> slot != null && kind.slot.number() == slot)
                .map(kind -> kind.nouns)
                .findFirst()
                .orElse(nouns(rarity));
        String[] name = itemName(nouns, rarity, random);
        return new ItemInfo(item.id(), name[0], name[1], randomDescription(rarity, random), item.graphics(),
                item.price(), item.rarity(), item.createdAt(), item.updatedAt(), item.stats(), item.level());
    }

    /** Whether a text of an item is a key of strings.csv (see {@link ItemInfo}). */
    static boolean isKey(String text) {
        return text != null && text.matches("(noun|item)\\.[a-z0-9_.]+");
    }

    /** Whether the forge can make an equipment of this item: its icon shows one, and it is not one already. */
    public static boolean forgeable(ItemInfo item) {
        return !item.equipable() && Equipment.forgeable(item.graphics()) != null;
    }

    /**
     * The key of strings.csv of a word of the catalogue: the prefix and the word without accents, in lower case, its
     * other characters made underscores ("porte-bonheur" is "noun.porte_bonheur"). The client's
     * tools/i18n-names.js writes the keys of strings.csv the same way.
     */
    static String key(String prefix, String word) {
        String slug = Normalizer.normalize(word, Normalizer.Form.NFD).replaceAll("[\\u0300-\\u036f]", "")
                .toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_").replaceAll("^_|_$", "");
        return prefix + slug;
    }

    /**
     * @param nouns "noun,gender" entries; the adjective comes from the rarity and agrees with the noun
     * @return the keys of the noun and of the adjective, which has the suffix ".f" for a feminine noun when the
     *         adjective has a feminine form
     */
    private static String[] itemName(List<String> nouns, Rarity rarity, RandomGenerator random) {
        List<String> adjectives = switch (rarity) {
            case UNCOMMON -> UNCOMMON_ADJECTIVE;
            case RARE -> RARE_ADJECTIVE;
            case EPIC -> EPIC_ADJECTIVE;
            case LEGENDARY -> LEGENDARY_ADJECTIVE;
            default -> COMMON_ADJECTIVE;
        };
        String[] adj = pick(adjectives, random).split(",");
        String[] item = pick(nouns, random).split(",");
        boolean feminine = adj.length > 1 && !adj[1].equals(adj[0]) && FEMININE.equals(item[1]);
        return new String[] {key("noun.", item[0]), key("adj.", adj[0]) + (feminine ? ".f" : "")};
    }

    private static List<String> nouns(Rarity rarity) {
        return rarity == Rarity.COMMON || rarity == Rarity.UNCOMMON ? COMMON_ITEM : RARE_ITEM;
    }

    private static final Pattern DESCRIPTION_KEY = Pattern.compile("item\\.desc\\.([a-z]+)\\.([0-9]{1,9})");

    private static final Pattern DESCRIPTION_INDEX = Pattern.compile("[0-9]{1,9}");

    /**
     * What the database keeps of a description: the index alone ("3") for the key of a description of the item's own
     * rarity ("item.desc.common.3" on a common item, whatever the case of the stored rarity), since the rarity has its
     * column. Anything else is kept whole: a tutorial key, or a key of another rarity than the item's, which the
     * index alone could not give back.
     */
    static String storedDescription(String key, String rarity) {
        if (key == null) {
            return null;
        }
        Matcher m = DESCRIPTION_KEY.matcher(key);
        return m.matches() && m.group(1).equalsIgnoreCase(rarity) ? m.group(2) : key;
    }

    /**
     * The key of a description read from the database: "3" on a "Common" item is "item.desc.common.3". A value that is
     * not an index is returned as it is (a whole key: written before update_020, or left whole by it). An index past
     * the end of the rarity's list, which only a rarity changed by hand can give, wraps around.
     */
    static String descriptionKey(String stored, String rarity) {
        if (stored == null || !DESCRIPTION_INDEX.matcher(stored).matches()) {
            return stored;
        }
        Rarity r = Rarity.fromValue(rarity);
        return "item.desc." + r.value() + "." + Integer.parseInt(stored) % descriptions(r).size();
    }

    /** The key of a random description of the rarity: "item.desc.common.3" for the fourth of the common ones. */
    private static String randomDescription(Rarity rarity, RandomGenerator random) {
        return "item.desc." + rarity.value() + "." + random.nextInt(descriptions(rarity).size());
    }

    private static List<String> descriptions(Rarity rarity) {
        return switch (rarity) {
            case UNCOMMON -> UNCOMMON_DESCRIPTION;
            case RARE -> RARE_DESCRIPTION;
            case EPIC -> EPIC_DESCRIPTION;
            case LEGENDARY -> LEGENDARY_DESCRIPTION;
            default -> COMMON_DESCRIPTION;
        };
    }

    private static String pick(List<String> list, RandomGenerator random) {
        return list.get(random.nextInt(list.size()));
    }
}
