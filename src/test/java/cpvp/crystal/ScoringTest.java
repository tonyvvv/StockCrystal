package cpvp.crystal;

import static cpvp.Fixtures.*;
import static org.junit.Assert.*;

import com.google.gson.JsonObject;
import cpvp.state.GameState;
import java.util.Arrays;
import org.junit.Test;

public class ScoringTest {
    private static final double EPS = 1e-9;
    private final CrystalMode mode = new CrystalMode();

    private double factor(GameState s, String name) {
        return mode.factors(s, 0)[Arrays.asList(mode.factorNames()).indexOf(name)];
    }

    @Test
    public void symmetricPositionScoresZeroAndScoreIsTheFactorSum() {
        GameState s = state(request());
        assertEquals(0, mode.score(s, 0), EPS);
        assertEquals(mode.factorNames().length, mode.factors(s, 0).length);

        JsonObject r = request();
        player(r, 0).addProperty("health", 13);
        inventory(r, 1).addProperty("pearls", 2);
        crystal(r, 2, 1, 0);
        s = state(r);
        assertEquals(Arrays.stream(mode.factors(s, 0)).sum(), mode.score(s, 0), EPS);
        assertEquals("zero-sum", -mode.score(s, 0), mode.score(s, 1), EPS);
    }

    @Test
    public void eachFactorRespondsToItsInput() {
        JsonObject r = request();
        player(r, 1).addProperty("health", 12);
        player(r, 1).addProperty("absorption", 2);
        assertEquals(mode.weights.health * 6, factor(state(r), "health"), EPS);

        r = request();
        inventory(r, 1).addProperty("totems", 1);
        assertEquals(mode.weights.totem * 2, factor(state(r), "totems"), EPS);
        player(r, 1).addProperty("totemEquipped", false);
        assertEquals(mode.weights.totemEquipped, factor(state(r), "totemEquipped"), EPS);

        r = request();
        hole(r, 0, 1, 0);
        assertEquals(mode.weights.hole, factor(state(r), "position"), EPS);

        r = request();
        inventory(r, 1).addProperty("pearls", 0);
        assertEquals(mode.weights.pearls * mode.weights.resourceCap, factor(state(r), "resources"), EPS);

        r = request();
        player(r, 1).addProperty("busyTicks", 5);
        assertEquals(mode.weights.tempo * 5, factor(state(r), "tempo"), EPS);

        r = request();
        crystal(r, 4, 1, 0); // next to p1, further from p0
        assertTrue(factor(state(r), "threat") > 0);
    }

    @Test
    public void terminalScoresPreferFastWinsSlowLossesAndTreatMutualDeathAsDraw() {
        GameState win = state(request());
        win.players[1].alive = false;
        assertEquals(mode.weights.win, mode.score(win, 0), EPS);
        assertEquals(-mode.weights.win, mode.score(win, 1), EPS);

        GameState later = state(request());
        later.players[1].alive = false;
        later.players[0].readyTick = 30;
        later.players[1].readyTick = 30;
        assertTrue(mode.score(win, 0) > mode.score(later, 0));
        assertTrue(mode.score(later, 1) > mode.score(win, 1));

        GameState draw = state(request());
        draw.players[0].alive = false;
        draw.players[1].alive = false;
        assertEquals(0, mode.score(draw, 0), EPS);
    }
}
