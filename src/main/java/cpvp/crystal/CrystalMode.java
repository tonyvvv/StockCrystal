package cpvp.crystal;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import cpvp.action.Action;
import cpvp.core.GameMode;
import cpvp.pattern.GameEvent;
import cpvp.pattern.PatternDetector;
import cpvp.pattern.AirAnchorPlace;
import cpvp.pattern.DTap;
import cpvp.pattern.FlowerAnchor;
import cpvp.pattern.HitCrystal;
import cpvp.pattern.LedgeCrystal;
import cpvp.pattern.MultiAnchor;
import cpvp.pattern.PearlToHoleAfterAnchor;
import cpvp.state.GameState;
import java.util.List;

/** 1v1 Crystal PvP: wires the mode's generator, simulator and evaluator behind {@link GameMode}. */
public final class CrystalMode implements GameMode {
    public static final String ID = "crystal_pvp";

    public final Rules rules;
    public final Weights weights;
    private final CrystalGenerator generator;
    private final CrystalSimulator simulator;
    private final CrystalEvaluator evaluator;

    public CrystalMode() { this(new Rules(), new Weights()); }

    public CrystalMode(Rules rules, Weights weights) {
        String problem = rules.validate();
        if (problem != null) throw new IllegalArgumentException(problem);
        this.rules = rules;
        this.weights = weights;
        generator = new CrystalGenerator(rules);
        simulator = new CrystalSimulator(rules);
        evaluator = new CrystalEvaluator(rules, weights);
    }

    @Override public String id() { return ID; }
    @Override public List<Action> generate(GameState state) { return generator.generate(state); }
    @Override public GameState apply(GameState state, Action action, List<GameEvent> events) { return simulator.apply(state, action, events); }
    @Override public String[] factorNames() { return CrystalEvaluator.NAMES; }
    @Override public double[] factors(GameState state, int perspective) { return evaluator.factors(state, perspective); }
    @Override public List<PatternDetector> patterns() {
        FlowerAnchor flower = new FlowerAnchor();
        flower.airborneTicks = rules.airborneTicks; // a player this mode's hits lift is not standing
        return List.of(new PearlToHoleAfterAnchor(), new DTap(), new AirAnchorPlace(), new HitCrystal(), new LedgeCrystal(), new MultiAnchor(), flower);
    }

    @Override
    public JsonObject describeConfig() {
        Gson g = new Gson();
        JsonObject o = new JsonObject();
        o.add("rules", g.toJsonTree(rules));
        o.add("weights", g.toJsonTree(weights));
        return o;
    }
}
