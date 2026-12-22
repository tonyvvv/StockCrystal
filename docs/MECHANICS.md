# What the engine simulates, and how accurately

Target: modern vanilla Java Edition (1.20+) 1v1 Crystal PvP. Every number below is a default in
`cpvp.crystal.Rules` and can be overridden per request.

**Status of the model.** The formulas marked "vanilla formula" follow the publicly known structure of
Minecraft's code. They were implemented from memory of that code and checked only against hand
calculations, not against a running game. Everything marked "approximation" is a deliberate simplification.
Treat scores as the output of this model, not as ground truth about Minecraft.

## Time and turns (approximation)

Minecraft is simultaneous and real-time. The engine gives each player a `readyTick`; whoever is ready first
acts, and each action makes its actor busy for a fixed number of ticks (place/hit crystal 1, anchor
place/charge 2, detonate 1, totem swap 2, pearl throw 2, obsidian 2, melee 1 (plus a 13-tick attack cooldown
that does not delay other actions), golden apple 32, wait 2,
walking 0.28 blocks/tick). Ties alternate. Consequences:

- No simultaneous actions, reaction time, ping, aim, or misclicks. Every action succeeds.
- Action durations are estimates of hotbar-swap and click speed, not measured values.
- Search depth counts actions, so "depth 4" covers a different number of ticks in different lines.

## Simulated

| Mechanic | Fidelity |
|----------|----------|
| Explosion damage vs distance | Vanilla formula: `(i*i+i)/2*7*2p+1`, `i = (1 - dist/2p) * exposure`, power 6 (crystal) / 5 (anchor) |
| Exposure (cover) | Vanilla ray layout (3x5x3 rays from the player's box); blocks are full cubes only |
| Difficulty scaling | Vanilla formula; default `normal` |
| Armor, toughness, Resistance, Protection / Blast Protection / Feather Falling | Vanilla formulas, from summed totals |
| Absorption, totem pop (health 1, absorption 8) | Modeled. Regeneration is not |
| Invulnerability frames | 10 ticks; only damage above the window's biggest hit lands |
| Crystal placement | On obsidian/bedrock, air above, no player or crystal in the way |
| Crystal chain reactions | A blast sets off every crystal in range with a clear line to it, same tick |
| Respawn anchors | Place, charge, detonate; block removed before the blast; inert in the Nether |
| Totem in hand vs in inventory | A spare totem does not save you unless equipped (2 ticks) |
| Holes | 4 blast-resistant sides + blast-resistant floor at feet level |

## Approximated

| Mechanic | What the engine does |
|----------|----------------------|
| Movement | One-block steps to block centres in 8 directions; step up 1, drop up to 3. No sprint-jumping, momentum, knockback, fall damage, elytra, or sub-block positioning |
| Ender pearls | Land at the chosen cell after `distance / 1.2` ticks (min 3), 5 fall damage, 20-tick cooldown. No trajectory, no collision with blocks on the way, never miss |
| Reach | Straight-line distance from the eye; no check that the clicked face is visible |
| Blocks broken by blasts | Every weak (`solid`) block within 3 blocks of the centre is removed. Vanilla uses randomised rays |
| Golden apple | Enchanted-apple absorption (16) and Resistance I when eating finishes; eating cannot be interrupted; no regeneration |
| Melee | Fixed damage per hit, 13-tick cooldown; no crits, shields, or sweeping |
| Knockback | Vertical only: a hit lifts a grounded victim 1 block for 10 ticks, during which they cannot walk. No horizontal push, no Knockback enchantment, no sprint-hit difference |
| Air anchor | One action: the charged anchor explodes and a new anchor appears in its place in the same tick. Whether 26.1.2 still allows this, and its exact timing, is unverified |
| Surround | Obsidian on the actor's own four sides only |
| Unknown blocks | Cannot be stood in, stood on, or built against; blasts pass through them (no assumed cover) |

## Not modeled

Beds, shields, bows, potions other than Resistance, armor durability and breaking, mining (including
breaking obsidian, anchors or surround blocks), pistons, crystal placement on moving entities, item
pickup, more than two players, hunger, fire, lava, water, cobwebs, slabs and other partial blocks,
server-specific anticheat or placement rules.

## Candidate generation

The generator proposes a capped, ranked subset of legal actions, not all of them: the 5 crystal spots and 2
anchor spots with the best estimated damage trade, pearls to the 2 nearest holes plus 1 escape square, 2
surround blocks, all 8 steps, plus hit-crystal, charge/detonate, melee, totem, apple and wait when
available. Crystal spots the actor could not reach to detonate are skipped. A strong move outside these caps
is invisible to the search. Raise the caps in `options.rules` at the cost of speed.

## Evaluation factors

Score = sum of the factors below, from the perspective player's side (zero-sum).

| Factor | Meaning | Default weight |
|--------|---------|----------------|
| `terminal` | +-10000 for a kill/death, minus 1 per tick so faster wins rank higher; 0 if both die | |
| `health` | (health + absorption) difference | 1 per point |
| `totems` | Totems held, counted up to 4 | 10 each |
| `totemEquipped` | Totem in hand right now | 8 |
| `position` | Cover at feet level: 1 in a hole, 0 in the open | 4 |
| `threat` | Damage that live crystals and charged anchors could deal to each side | 0.3 per point |
| `resources` | Crystals, usable anchors, pearls, apples, obsidian, each counted up to 8 | 0.05 to 0.5 each |
| `tempo` | Who is free to act sooner | 0.1 per tick, max 20 |

The weights are hand-picked starting values. They have not been tuned against real matches.

## Search

Iterative-deepening minimax, alpha-beta below the root, every root action searched with a full window so
all candidate scores are exact for the reached depth. No transposition table and no quiescence search:
a line that stops with a crystal placed but not yet hit is scored statically (`pvEndsUnsettled` flags this).
Measured speed on a 2-core cloud VM: roughly 18,000 to 28,000 nodes per second, so depth 4 takes a few
seconds and a full anchor play (place, charge, detonate, then pearl) is usually beyond the horizon unless
the anchor already exists.

## Patterns

`pearl_to_hole_after_anchor` reports the observed sequence *detonate_anchor -> throw_pearl -> pearl_land* by
one player with `confidence = timing x geometry x landingObserved`:

- `timing`: 1 if the pearl is thrown within 10 ticks of the detonation, falling linearly to 0 at 40 ticks.
- `geometry`: 1 if the landing cell is a hole, 0.5 if exactly one of its four sides or floor is not
  blast-resistant, 0 otherwise; 0.5 with the note `geometry_unknown` when blocks are unknown.
- `landingObserved`: 1 with a `pearl_land` event, 0.8 (note `landing_not_observed`) when only the throw's
  target is known.

`d_tap` reports *totem_pop -> death* of one player with no `equip_totem` by them in between.
`confidence = timing x attribution`: timing is 1 up to 15 ticks between pop and death, falling to 0 at 40;
attribution is 1 when both hits came from the same other player, 0.7 when an attacker is unknown, 0.5 when
two different players landed them. In the simulator a second hit inside the 10-tick invulnerability window
only deals the excess over the first, so a d-tap needs a bigger second blast or a hit after the window, and
it only works if the victim does not re-equip (2 ticks in the model, which is faster than most humans).

`air_anchor` reports *detonate_anchor -> place_anchor* by one player at the same block.
`confidence = timing x geometry`: timing is 1 up to 1 tick apart, falling to 0 at 4; geometry is 1 when no
solid block touches the position, 0.5 when a neighbouring block would have allowed a normal placement
(`placement_had_support`) or the blocks are unknown.

`hit_crystal` reports *melee -> place_crystal -> attack_crystal* by one player. `confidence = timing x
geometry`: timing is 1 when the crystal goes off within 10 ticks of the hit, falling to 0 at 20; geometry is
1 when the crystal is within 2 columns of the victim's, 0.5 three columns away, 0 beyond; 0.5 when the
victim's position was not recorded. The distance is taken where the victim is when the crystal goes off if
the attack knows it (replays; players often place the crystal where the knockback is taking them), else
where they were hit. Each hit makes at most one move, with the first crystal after it that scores; later
crystals (spam, another spot, a pause), further hits before that crystal went off, and crystals on its spot
each within 10 ticks of the last are its follow-up. When the blocks show the victim on a ledge beside that
crystal (below), where they were hit or where they are when it goes off, the move is a `ledge_crystal`
instead, with the same confidence: one move never gets both labels.

`ledge_crystal` reports an *attack_crystal* beside an opponent standing on a ledge: they are on the ground
(not in the air), on a block under some part of them (a player is 0.6 wide) in a column touching the
crystal's, the crystal is level with their feet, and its obsidian was placed during the fight (a
`place_block` event) with a side open, so it sits in the drop beside the ledge rather than in a floor that
was there all along. A hit first is optional; with one it is scored as a hit-crystal (above). Without one,
where the opponent stood comes from the attack (replays of recordings have it; request events do not) or from
the player's hits on them in the 20 ticks before, since a hit knocks them off the ledge or into the air before
the crystal goes off; the best of these counts, and `confidence = geometry`: 1 as described, 0.5 with the
note `geometry_unknown` when blocks are unknown. Crystals blown up on the same spot afterwards, each within 10
ticks of the last, are its follow-up: how many still hit depends on what is behind the opponent, so they
never count as more ledge crystals.

`double_anchor` and `triple_anchor` report one player blowing up anchors (*detonate_anchor*) back to back,
each under 10 ticks (half a second) after the one before: two is a double anchor, three or more a triple anchor
(`components.anchors` has the count, `components.slowestGapTicks` the longest gap). Each run is reported once,
with confidence 1; anchors further apart are separate moves.

These definitions are this project's reading of community terms. If your community means something else
by a name, change the detector, not the label.

A match says the sequence happened with that timing and geometry. It does not say the play was intended,
or good. For replay events the geometry is read from the snapshot's blocks (note
`geometry_from_snapshot_world`), which may differ from the blocks at the time of the landing.
