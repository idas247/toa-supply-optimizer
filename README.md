# ToA Supply Optimizer (RuneLite Plugin)

Optimizes **Tombs of Amascut** Helpful Spirit (**Life**, **Chaos**, **Power**) selections across a RuneLite party, accounting for live supply pouch + inventory doses, active invocations, and two-stage Spirit #1 -> Spirit #2 lookahead.

## Features
- **Zero-Setup Party Sync**: Piggybacks on RuneLite's core `PartyService` (the same party session used by **Hub Party Panel**).
- **Built-in Supply Pouch & Gear Tracker**: Tracks `TOA_MIDRAIDLOOT_BAG` (with withdraw/resupply delta tracking), inventory brews/restores/Sanfews, Keris Partisan of the Sun, and Ironman/Main/GIM shareability.
- **Invocation-Aware Scoring**: Auto-reads Raid Level and active invocations from the ToA Party Board with bundle-based inference fallback and manual overrides:
  - Supply invocations: None (100%), Need Some Help? (66%), Need Less Help? (33%), No Help Needed (10%)
  - **Dehydration** (zeroes out Ambrosia/Nectar/Brew healing value; prioritizes Tears/Scarabs/Silk)
  - **On a Diet** (zeroes out Silk Dressings and adjusts Spirit #2 Life distribution)
  - **Overly Draining** (boosts Liquid Adrenaline & prayer sustain)
- **Two-Stage Spirit #1 Lookahead & Exact Spirit #2 Solver**:
  - At **Spirit #1**, evaluates exact group combinations against calibrated Spirit #2 roll distributions with tunable **Strategy Preset**, **Spirit #1 Lookahead Style**, and **Paths 3-4 Supply Burn**, displaying Wardens target-hit probability.
  - At **Spirit #2**, solves the exact global group optimum (`3^N`) and outputs a minimal **Drop & Share Plan** between shareable teammates (isolating Ironmen and distinguishing pre-room Salt shares from Nexus drops).
  - Automatically recalibrates recommendations if a teammate picks a different bundle.
- **In-Game Overlays**:
  - Color-coded Helpful Spirit highlight (**Life** = Green, **Chaos** = Orange, **Power** = Cyan)
  - Inventory & Supplies pouch withdraw/drop highlights + amber `SYNC` indicator when pouch contents need confirmation
  - Nexus ground-item `PICK UP` / teammate name labels for dropped supplies
- **Pre-Raid Supply Planner**: Collapsible side-panel simulator to test Spirit #1 / Spirit #2 rolls with your live party and board invocations before starting the raid.

## Running & Testing Locally

```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk@11/libexec/openjdk.jdk/Contents/Home
export PATH="$JAVA_HOME/bin:$PATH"

# Run unit tests & build
./gradlew test build

# Launch RuneLite in developer mode with this plugin loaded
./gradlew run
```
