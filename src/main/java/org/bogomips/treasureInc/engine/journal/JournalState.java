package org.bogomips.treasureInc.engine.journal;

import com.fasterxml.jackson.annotation.JsonProperty;
import org.bogomips.treasureInc.engine.journal.JournalCatalog.Journal;
import org.bogomips.treasureInc.engine.journal.JournalCatalog.Step;
import org.bogomips.treasureInc.engine.quest.QuestCatalog.Metric;

import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Where a player is in a journal.
 *
 * @param progress  how many times each step was counted, by step id, its goal at most; absent: never
 * @param claimed   the steps whose reward was taken, and the end of the journal once its own was
 * @param presented whether the client showed the journal to the player
 */
public record JournalState(
        @JsonProperty("progress") Map<String, Integer> progress,
        @JsonProperty("claimed") Set<String> claimed,
        @JsonProperty("presented") boolean presented) {

    public static final JournalState EMPTY = new JournalState(Map.of(), Set.of(), false);

    public JournalState {
        progress = progress == null ? Map.of() : Map.copyOf(progress);
        claimed = claimed == null ? Set.of() : Set.copyOf(claimed);
    }

    public int progress(Step step) {
        return Math.min(step.goal(), progress.getOrDefault(step.id(), 0));
    }

    public boolean isCompleted(Step step) {
        return progress(step) >= step.goal();
    }

    public boolean isClaimed(String id) {
        return claimed.contains(id);
    }

    public boolean isClaimable(Step step) {
        return isCompleted(step) && !isClaimed(step.id());
    }

    /** Every step is done and its reward taken: the last reward may be. */
    public boolean isEndReached(Journal journal) {
        return journal.steps().allMatch(step -> isCompleted(step) && isClaimed(step.id()));
    }

    /** The last reward was taken: nothing is left to do. */
    public boolean isFinished(Journal journal) {
        return isClaimed(journal.end());
    }

    public int completed(Journal journal) {
        return (int) journal.steps().filter(this::isCompleted).count();
    }

    /** How many rewards wait to be taken, the last one included. */
    public int claimable(Journal journal) {
        return (int) journal.steps().filter(this::isClaimable).count()
                + (isEndReached(journal) && !isFinished(journal) ? 1 : 0);
    }

    /** A copy where the steps that count these metrics moved forward; this one when none did. */
    public JournalState plus(Journal journal, Map<Metric, Integer> amounts) {
        Map<String, Integer> all = new TreeMap<>(progress);
        journal.steps().forEach(step -> {
            int amount = Math.max(0, amounts.getOrDefault(step.metric(), 0));
            if (amount > 0) {
                all.put(step.id(), (int) Math.min(step.goal(), (long) progress(step) + amount));
            }
        });
        return all.equals(progress) ? this : new JournalState(all, claimed, presented);
    }

    public JournalState withClaimed(String id) {
        Set<String> all = new TreeSet<>(claimed);
        all.add(id);
        return new JournalState(progress, all, presented);
    }

    public JournalState withPresented() {
        return new JournalState(progress, claimed, true);
    }
}
