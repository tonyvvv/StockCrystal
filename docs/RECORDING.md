# Recording format v1

A recording is what the CrystalAnalysis mod writes for one fight and what `StockCrystal validate` reads.

```jsonc
{
  "recordingVersion": "1.0",
  "minecraftVersion": "26.1.2",
  "options": {},                 // optional, same as a request's options (rules / assumptions)
  "frames": [                    // one per recorded tick: the world at the END of that tick
    {
      "tick": 1200,
      "dimension": "overworld",
      "players": [ ],            // exactly two, same fields as API v1 state.players
      "blocks": { },             // same as API v1 state.blocks; may be omitted when unchanged since the last frame
      "crystals": [[2, 1, 0]]
    }
  ],
  "events": [                    // ordered by tick
    {"tick": 1201, "actor": "Steve", "type": "attack_crystal", "pos": [2, 1, 0], "inferred": false}
  ]
}
```

A frame is an API v1 `state` object, so anything the recorder cannot see (the opponent's inventory, for
example) is simply left out and the engine's documented assumptions apply.

Event types: `place_crystal`, `attack_crystal`, `place_anchor`, `charge_anchor`, `detonate_anchor`,
`throw_pearl`, `pearl_land`, `melee`, `equip_totem`, `totem_pop`, `death`. For `totem_pop`, `death` and
`equip_totem` the `actor` is the player it happened to. `inferred: true` marks events or actors the recorder
deduced instead of observing directly (see the mod's README).

## What validation checks

| Check | How |
|-------|-----|
| `damage` | For each `attack_crystal` / `detonate_anchor`: simulate the blast on the frame before the event, compare each player's health + absorption loss with the frame at the event. Mismatch beyond 0.5 health |
| `totem_pop` | Same blasts: did the simulator pop a totem exactly when a `totem_pop` event was recorded for that player and tick |
| `pearl_flight` | For each `pearl_land`: predicted flight ticks for that distance vs recorded ticks since the matching `throw_pearl`. Mismatch beyond 2 ticks |

Events are skipped, with a reason, when frames are missing around them, when several explosions were
triggered in the same tick, or when a frame is rejected by the normal request validation.

The damage comparison also absorbs anything else that changed health in that tick (regeneration, a second
damage source), so a few small mismatches are expected noise; a consistent offset is a model error.
