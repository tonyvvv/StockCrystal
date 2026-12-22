package cpvp.action;

import cpvp.state.BlockPos;

/** Action vocabulary of the Crystal PvP mode. Other modes can add their own Action records. */
public final class Actions {
    private Actions() {}

    /** pos = the air cell the crystal will occupy (the block below must be obsidian or bedrock). */
    public record PlaceCrystal(BlockPos pos) implements Action { public String type() { return "place_crystal"; } }
    /** pos = cell of an existing crystal; hitting it detonates it. */
    public record AttackCrystal(BlockPos pos) implements Action { public String type() { return "attack_crystal"; } }
    public record PlaceAnchor(BlockPos pos) implements Action { public String type() { return "place_anchor"; } }
    public record ChargeAnchor(BlockPos pos) implements Action { public String type() { return "charge_anchor"; } }
    public record DetonateAnchor(BlockPos pos) implements Action { public String type() { return "detonate_anchor"; } }
    /** Detonates the charged anchor at pos and, in the same click, places a fresh anchor where it was ("airplace"). */
    public record AirAnchor(BlockPos pos) implements Action { public String type() { return "air_anchor"; } }
    /** pos = destination feet cell (one block step, possibly up or down). */
    public record Move(BlockPos pos) implements Action { public String type() { return "move"; } }
    /** pos = intended landing feet cell. */
    public record ThrowPearl(BlockPos pos) implements Action { public String type() { return "throw_pearl"; } }
    /** Places obsidian at pos. */
    public record PlaceBlock(BlockPos pos) implements Action { public String type() { return "place_block"; } }
    public record Melee() implements Action { public String type() { return "melee"; } }
    public record EquipTotem() implements Action { public String type() { return "equip_totem"; } }
    public record EatGapple() implements Action { public String type() { return "eat_gapple"; } }
    public record Wait() implements Action { public String type() { return "wait"; } }
}
