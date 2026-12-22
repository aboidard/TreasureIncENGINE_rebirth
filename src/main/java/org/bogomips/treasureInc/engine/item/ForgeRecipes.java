package org.bogomips.treasureInc.engine.item;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.bogomips.treasureInc.engine.item.Equipment.Kind;
import org.bogomips.treasureInc.engine.item.ItemCatalog.Rarity;
import org.bogomips.treasureInc.engine.material.Materials;

import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * The ingots and the cloth the forge asks, besides the gold, to make an equipment of an item. The rarer the item,
 * the rarer the material and the more of it; the kind says which one: a helmet asks for ingots, boots for cloth, an
 * armor for both. From a rarity on (epic), every kind asks for both: the one it does not use at first is added, at a
 * smaller share. A recipe is a map of material keys ("ingot_4") to counts.
 */
@ApplicationScoped
public class ForgeRecipes {

    private final Map<Rarity, Tier> tiers;
    private final Map<Kind, int[]> shares;
    private final Rarity bothFrom;
    private final int secondaryPercent;

    @Inject
    ForgeRecipes(ForgeRecipesConfig config) {
        this(tiers(config), shares(config), Rarity.fromValue(config.bothFrom()), config.secondaryPercent());
    }

    ForgeRecipes(Map<Rarity, Tier> tiers, Map<Kind, int[]> shares, Rarity bothFrom, int secondaryPercent) {
        for (Rarity rarity : Rarity.values()) {
            Tier tier = tiers.get(rarity);
            if (tier == null || tier.count() < 1 || tier.ingotGrade() < 1 || tier.ingotGrade() > Materials.GRADES
                    || tier.clothGrade() < 1 || tier.clothGrade() > Materials.GRADES) {
                throw new IllegalArgumentException("engine.forge.recipes.rarities." + rarity.value()
                        + ": a count and grades from 1 to " + Materials.GRADES + " are needed");
            }
        }
        for (Kind kind : Kind.values()) {
            int[] share = shares.get(kind);
            if (share == null || share[0] < 0 || share[1] < 0 || share[0] + share[1] == 0) {
                throw new IllegalArgumentException("engine.forge.recipes.kinds." + kind.name().toLowerCase(Locale.ROOT)
                        + ": a share of ingots or of cloth is needed");
            }
        }
        if (secondaryPercent < 1) {
            throw new IllegalArgumentException("engine.forge.recipes.secondary-percent must be at least 1");
        }
        this.tiers = new EnumMap<>(tiers);
        this.shares = new EnumMap<>(shares);
        this.bothFrom = bothFrom;
        this.secondaryPercent = secondaryPercent;
    }

    /** The recipe of an item of this rarity, made an equipment of this kind: never empty. */
    Map<String, Integer> of(Kind kind, Rarity rarity) {
        Tier tier = tiers.get(rarity);
        int[] share = shares.get(kind);
        int ingots = share[0];
        int cloth = share[1];
        if (rarity.ordinal() >= bothFrom.ordinal()) {
            // the material the kind does not use comes in too
            if (ingots == 0) {
                ingots = secondaryPercent;
            }
            if (cloth == 0) {
                cloth = secondaryPercent;
            }
        }
        Map<String, Integer> recipe = new LinkedHashMap<>();
        if (ingots > 0) {
            recipe.put(Materials.ingot(tier.ingotGrade()), units(tier.count(), ingots));
        }
        if (cloth > 0) {
            recipe.put(Materials.cloth(tier.clothGrade()), units(tier.count(), cloth));
        }
        return recipe;
    }

    /** The recipe to forge this ordinary item; empty when its icon shows no equipment. */
    public Map<String, Integer> of(ItemInfo item) {
        Equipment.Forgeable forgeable = Equipment.forgeable(item.graphics());
        return forgeable == null ? Map.of() : of(forgeable.kind(), Rarity.fromValue(item.rarity()));
    }

    /** All the recipes, for the client: kind ("sword"...) then rarity ("common"...) then the materials and counts. */
    public Map<String, Object> byKind() {
        Map<String, Object> all = new LinkedHashMap<>();
        for (Kind kind : Kind.values()) {
            Map<String, Object> byRarity = new LinkedHashMap<>();
            for (Rarity rarity : Rarity.values()) {
                byRarity.put(rarity.value(), of(kind, rarity));
            }
            all.put(kind.name().toLowerCase(Locale.ROOT), byRarity);
        }
        return all;
    }

    /** The sprites of the items the forge accepts, with the kind of each one ("sword", "boots"...). */
    public static Map<String, String> kindsBySprite() {
        Map<String, String> kinds = new LinkedHashMap<>();
        for (Integer sprite : Equipment.forgeableSprites()) {
            kinds.put(String.valueOf(sprite), Equipment.forgeable(sprite).kind().name().toLowerCase(Locale.ROOT));
        }
        return kinds;
    }

    private static int units(int count, int percent) {
        return Math.max(1, (int) Math.ceil(count * percent / 100.0));
    }

    record Tier(int ingotGrade, int clothGrade, int count) {
    }

    private static Map<Rarity, Tier> tiers(ForgeRecipesConfig config) {
        Map<Rarity, Tier> tiers = new EnumMap<>(Rarity.class);
        config.rarities().forEach((name, r) -> tiers.put(Rarity.fromValue(name),
                new Tier(r.ingotGrade(), r.clothGrade(), r.count())));
        return tiers;
    }

    private static Map<Kind, int[]> shares(ForgeRecipesConfig config) {
        Map<Kind, int[]> shares = new EnumMap<>(Kind.class);
        config.kinds().forEach((name, s) -> shares.put(Kind.valueOf(name.toUpperCase(Locale.ROOT)),
                new int[] {s.ingot(), s.cloth()}));
        return shares;
    }
}
