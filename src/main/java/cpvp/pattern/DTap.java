package cpvp.pattern;

import cpvp.state.World;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Observed sequence: a player's totem pops and the same player dies shortly after without re-equipping a totem
 * ("d-tap" / double tap). confidence = timing x attribution:
 *   timing       1 when death follows the pop within fullConfidenceTicks, falling linearly to 0 at maxGapTicks
 *   attribution  1 when both hits come from the same other player, 0.7 when an attacker is unknown,
 *                0.5 when the two hits come from different players (a pop or kill by the victim's own crystal or anchor
 *                is a hit they landed themselves)
 */
public final class DTap implements PatternDetector {
    public static final String ID = "d_tap";
    private static final Set<String> ATTACKS = Set.of("attack_crystal", "detonate_anchor", "melee");
    // Hits inside the 10-tick invulnerability window mostly do nothing, so a real second hit lands around tick 10+.
    public int fullConfidenceTicks = 15;
    public int maxGapTicks = 40;

    @Override public String id() { return ID; }

    @Override
    public List<PatternMatch> detect(List<GameEvent> events, World world) {
        List<PatternMatch> out = new ArrayList<>();
        for (int d = 0; d < events.size(); d++) {
            GameEvent death = events.get(d);
            if (!death.type().equals("death") || death.actor() == null) continue;
            String victim = death.actor();

            int p = d - 1; // the victim's latest pop before the death; a re-equip in between cancels the pattern
            while (p >= 0 && !(events.get(p).type().equals("totem_pop") && victim.equals(events.get(p).actor()))) {
                if (events.get(p).type().equals("equip_totem") && victim.equals(events.get(p).actor())) p = 0;
                p--;
            }
            if (p < 0) continue;
            GameEvent pop = events.get(p);
            double timing = PatternDetector.timing(death.tick() - pop.tick(), fullConfidenceTicks, maxGapTicks);

            GameEvent first = lastAttack(events, p, -1, victim, true), second = lastAttack(events, d, p, victim, true);
            if (first != null && second != null && victim.equals(first.actor()) && victim.equals(second.actor())) {
                // both their own blasts: the rule names no case for that, so the other players' latest attacks count
                first = lastAttack(events, p, -1, victim, false);
                second = lastAttack(events, d, p, victim, false);
            }
            List<String> notes = new ArrayList<>();
            double attribution = 1;
            if (first == null || second == null || first.actor() == null || second.actor() == null) {
                attribution = 0.7;
                notes.add("attacker_unknown");
            } else if (!first.actor().equals(second.actor())) {
                attribution = 0.5;
                notes.add("different_attackers");
            }
            double confidence = timing * attribution;
            if (confidence <= 0) continue;

            Map<String, Double> parts = new LinkedHashMap<>();
            parts.put("timing", timing);
            parts.put("attribution", attribution);
            parts.put("gapTicks", (double) (death.tick() - pop.tick()));
            List<GameEvent> seq = new ArrayList<>();
            if (first != null) seq.add(first);
            seq.add(pop);
            if (second != null) seq.add(second);
            seq.add(death);
            out.add(new PatternMatch(ID, confidence, parts, seq, notes));
        }
        return out;
    }

    /**
     * The hit with index in (after, before): the latest attack by another player or, with ownBlasts, the victim's own crystal
     * or anchor blast when that is later; another player's attack in the same tick wins. Their own melee cannot hit them.
     */
    private static GameEvent lastAttack(List<GameEvent> events, int before, int after, String victim, boolean ownBlasts) {
        GameEvent own = null;
        for (int i = before - 1; i > after; i--) {
            GameEvent e = events.get(i);
            if (!ATTACKS.contains(e.type())) continue;
            if (own != null && e.tick() != own.tick()) break;
            if (!victim.equals(e.actor())) return e;
            if (ownBlasts && own == null && !e.type().equals("melee")) own = e;
        }
        return own;
    }
}
