# API v1

One JSON request in, one JSON result out. `apiVersion` is `major.minor`; the engine accepts any `1.x`
request. Unknown fields are rejected, so a typo cannot silently change an analysis. Minor versions may add
optional request fields and result fields; removing or changing one bumps the major version.

## Request

```jsonc
{
  "apiVersion": "1.0",                 // required
  "mode": "crystal_pvp",               // optional, default crystal_pvp
  "perspective": "p1",                 // required: id of the player to analyse; must be free to act
  "limits": {"maxDepth": 4, "maxNodes": 200000, "maxTimeMs": 5000},   // optional; these are the defaults
  "options": {
    "rules": {},                       // overrides for cpvp.crystal.Rules fields
    "weights": {},                     // overrides for cpvp.crystal.Weights fields
    "assumptions": {}                  // overrides for cpvp.api.Assumptions fields
  },
  "state": {
    "tick": 1200,                      // optional absolute tick of the snapshot, default 0
    "dimension": "overworld",          // overworld | nether | end; anchors do not explode in the nether
    "players": [                       // exactly two
      {
        "id": "p1",                    // required
        "pos": [0.5, 1.0, 0.5],        // required, feet position
        "health": 20,                  // required, > 0
        "absorption": 0,
        "armor": {"points": 20, "toughness": 12, "protection": 12, "blastProtection": 4, "featherFalling": 4},
        "effects": {"resistance": 0},
        "inventory": {"crystals": 64, "anchors": 8, "glowstone": 8, "pearls": 16, "totems": 3, "gapples": 8, "obsidian": 64},
        "totemEquipped": true,         // one of `totems` is in a hand
        "meleeDamage": 8,              // raw damage of one weapon hit
        "busyTicks": 0,                // ticks until this player can act
        "pearlCooldownTicks": 0
      }
    ],
    "blocks": {
      "bounds": {"min": [-12, 0, -12], "max": [12, 6, 12]},   // required, inclusive, at most 2,000,000 cells
      "default": "air",                // content of unlisted cells inside the bounds
      "outside": "unknown",            // what lies beyond the bounds
      "fills": [{"from": [-12, 0, -12], "to": [12, 0, 12], "type": "obsidian"}],
      "list": [{"pos": [3, 1, 0], "type": "respawn_anchor_charged"}]   // applied after fills
    },
    "crystals": [[2, 1, 0]],           // cell each end crystal stands in (the block below is its base)
    "pearls": [{"owner": "p1", "target": [-9, 1, 0], "landTick": 1206}]   // pearls already in flight
  },
  "events": [                          // optional recent history, ordered by tick, for pattern detection only
    {"tick": 1180, "actor": "p1", "type": "detonate_anchor", "pos": [1, 1, 0]},
    {"tick": 1184, "actor": "p1", "type": "throw_pearl", "pos": null},
    {"tick": 1193, "actor": "p1", "type": "pearl_land", "pos": [-9, 1, 0]}
  ]
}
```

Block types: `air`, `obsidian`, `bedrock`, `solid` (any full block a blast can break), `respawn_anchor`,
`respawn_anchor_charged`, `unknown`.

**Incomplete data.** Any of `absorption`, `armor.*`, `effects.*`, `inventory.*`, `totemEquipped` and
`meleeDamage` may be omitted or `null`. The engine then uses the value from `Assumptions` (default: full
netherite with Protection IV, a stocked kit, totem in hand) and lists the JSON path in
`uncertainty.assumedFields`. Unobserved blocks should be sent as `unknown`, not guessed.

Event `type` uses the action names below plus `pearl_land`, `totem_pop` and `death` (for those two, `actor` is
the player it happened to). A `melee` event's `pos` is the victim's feet cell. A `place_block` event marks a
block placed during the fight (`ledge_crystal` needs one under its crystal; `hit_crystal` lists it as a step).
Request events carry no exact player positions, only block cells, so `hit_crystal` cannot tell whether the victim
was in the air (note `airborne_unknown`) and `flower_anchor` cannot tell whether the anchor was at the placer's head
level (note `actor_pos_unknown`); each counts that part as 0.5. Events never affect search or scores.

Pattern ids: `pearl_to_hole_after_anchor`, `d_tap`, `air_anchor`, `hit_crystal`, `ledge_crystal`, `double_anchor`,
`triple_anchor`, `flower_anchor` (definitions in MECHANICS.md).

## Result

```jsonc
{
  "apiVersion": "1.0", "engineVersion": "0.2.0", "mode": "crystal_pvp", "perspective": "p1", "tick": 1200,
  "rootEval": {"score": 0.0, "factors": {"terminal": 0, "health": 0, "totems": 0, "totemEquipped": 0,
                                         "position": 0, "threat": 0, "resources": 0, "tempo": 0}},
  "candidates": [                      // every generated root action, best first
    {
      "rank": 1,                       // null if no depth was completed
      "action": {"type": "place_crystal", "pos": [3, 1, 1]},
      "score": 1.88,                   // minimax value at stats.depthReached; null if no depth was completed
      "pv": [{"tick": 1200, "actor": "p1", "action": {"type": "place_crystal", "pos": [3, 1, 1]}}],
      "pvEndEval": {"score": 1.88, "factors": {}},   // static evaluation where the line ends
      "pvEndsUnsettled": true,         // crystals or pearls still live at the end of the line
      "patterns": []                   // patterns found inside this line
    }
  ],
  "observedPatterns": [                // patterns found in the request's `events`
    {"id": "pearl_to_hole_after_anchor", "confidence": 1.0,
     "components": {"timing": 1.0, "geometry": 1.0, "landingObserved": 1.0, "gapTicks": 4.0},
     "sequence": [{"tick": 1180, "actor": "p1", "type": "detonate_anchor", "pos": [1, 1, 0]}],
     "notes": ["geometry_from_snapshot_world"]}
  ],
  "stats": {"depthReached": 4, "nodes": 54268, "stoppedBy": "DEPTH", "rootActions": 21, "elapsedMs": 2562,
            "limits": {"maxDepth": 4, "maxNodes": 150000, "maxTimeMs": 20000}},
  "uncertainty": {
    "searchComplete": true,            // false when stopped by NODES, TIME or CANCELLED
    "bestScoreByDepth": [1.39, 0.0, 3.42, 1.88],
    "scoreSwingLastDepth": 1.53,       // large = the evaluation has not settled
    "bestMargin": 0.10,                // gap between the top two candidates
    "bestPvEndsUnsettled": true,
    "unknownBlocks": 0,
    "assumedFields": []
  },
  "config": {"rules": {}, "weights": {}}   // effective settings, for reproducing the analysis
}
```

Scores are from the perspective player's side, in rough health-point units; about +-10000 means a forced
kill or death inside the searched depth. They are raw engine output, not a judgement of a human's play.

`stoppedBy`: `DEPTH` (reached `maxDepth`), `EXHAUSTED` (searched every line to the end before that),
`NODES`, `TIME`, `CANCELLED`. Results always come from the last fully completed depth.

**Determinism.** For the same request, the result is identical except `stats.elapsedMs`, provided the
search ends by `DEPTH`, `EXHAUSTED` or `NODES`. A search ended by `TIME` or `CANCELLED` depends on the
clock: it may complete a different depth from run to run.

**Bounds.** `maxDepth` <= 64, `maxNodes` <= 50,000,000, `maxTimeMs` <= 600,000, world <= 2,000,000 cells,
lists <= 10,000 entries. Requests beyond these are rejected.

## Actions

| type | pos | meaning |
|------|-----|---------|
| `place_crystal` | cell the crystal occupies | needs obsidian/bedrock below |
| `attack_crystal` | crystal's cell | detonates it |
| `place_anchor`, `charge_anchor`, `detonate_anchor` | anchor block | three separate steps |
| `air_anchor` | charged anchor block | detonates it and places a new anchor in the same spot in one click; appears in event lists as `detonate_anchor` + `place_anchor` |
| `move` | destination feet cell | one block, may step up 1 or drop up to 3 |
| `throw_pearl` | landing feet cell | lands later, see MECHANICS |
| `place_block` | block position | obsidian beside the actor |
| `melee`, `equip_totem`, `eat_gapple`, `wait` | none | |

## Errors

`InvalidInputException` carries `code` and the JSON `path` of the problem. Codes: `malformed_json`,
`missing_field`, `unknown_field`, `invalid_type`, `invalid_value`, `too_large`, `unsupported`,
`unsupported_api_version`, `unknown_mode`, `perspective_not_to_move`.
