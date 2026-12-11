# ToA Supply Optimizer

A RuneLite plugin that optimizes **Tombs of Amascut** Helpful Spirit (**Life**, **Chaos**, **Power**) selections across a party, accounting for live supply pouch + inventory doses, active invocations, OSRS Main/GIM/Ironman drop rules, and two-stage Spirit #1 -> Spirit #2 lookahead.

## How It Works
Join the same **RuneLite Party** (the same session used by Hub Party Panel) as your teammates — no side-panel interaction is required during the raid:

1. **Auto-Synced Invocations & Supplies**:
   - Viewing the ToA Party Board in the lobby automatically reads Raid Level and active invocations (**Need Some Help?**, **Need Less Help?**, **No Help Needed**, **Dehydration**, **On a Diet**, **Overly Draining**, **Quiet/Deadly Prayers**) and syncs them across the party.
   - Built-in inventory and ToA Supplies pouch tracking stays up to date automatically (highlighting the pouch in amber `SYNC` if opening it is needed to confirm exact contents).
2. **Account-Aware Sharing (Main / GIM / Ironman)**:
   - Automatically detects Main, Group Ironman (including matching GIM group name), and Ironman accounts:
     - **Mains** share with Mains and can pick up surplus drops from GIMs and Ironmen.
     - **GIMs** share internally with same-group GIMs and can drop surplus to Mains (never receive from Mains, Ironmen, or other GIM groups).
     - **Ironmen** never receive drops from teammates and can drop surplus supplies to Mains.
3. **Helpful Spirit Highlighting & Recalibration**:
   - As teammates open the Helpful Spirit, an amber `WAITING ON PARTY` banner tracks scan progress, then highlights your optimal choice (**Life** = Green, **Chaos** = Orange, **Power** = Cyan).
   - At **Spirit #1**, evaluates group picks using two-stage Spirit #2 lookahead; at **Spirit #2**, solves the exact group optimum and generates a minimal drop/share plan.
   - Automatically recalibrates if a teammate claims a different bundle.
4. **Nexus Drop & Pickup Overlays**:
   - Highlights items to withdraw from the Supplies pouch (`OUT`) or drop/share from inventory (`DRP` / `SHR`).
   - Highlights dropped supplies meant for you in green (`PICK UP`) and labels teammates' drops cleanly above the item (`For <Name>`).
5. **Optional Side Panel**:
   - Adjust high-level strategy presets (**Balanced (Meta)**, **Max Safety**, **Speed / Max DPS**, **High-Invo Dehydration**), Spirit #1 lookahead style, and Paths 3-4 supply burn.
   - Manually add/edit teammates if raiding with friends who do not have the plugin installed.

## Building Locally

Requires **Java 11**:

```bash
# Run unit tests & build
./gradlew test build

# Launch RuneLite in developer mode with this plugin loaded
./gradlew run
```
