<h1 align="center">
  [SBO] SkyblockOverhaul: Mod for Hypixel SkyBlock
</h1>


<div align="center">
  
[![Discord](https://img.shields.io/discord/1163913835514699886?label=discord&color=9089DA&logo=discord&style=for-the-badge)](https://discord.gg/QvM6b9jsJD)
</div>

## What it does

[SBO] SkyblockOverhaul is a Hypixel SkyBlock mod for Minecraft Fabric, made mainly for the Diana event. It also has the SBO Party Finder, a profile viewer, trackers and QOL features. It runs on Minecraft 26.2, 26.3, 26.4 and 26.4.1.

---

## Table of Contents

- [Installation](#installation)
- [Features](#features)
  - [Diana Burrows](#diana-burrows)
  - [Waypoints](#waypoints)
  - [Diana Warp](#diana-warp)
  - [Diana Trackers](#diana-trackers)
  - [Loot Announcers](#loot-announcers)
  - [Rare Mob Features](#rare-mob-features)
  - [Diana Guide](#diana-guide)
  - [Party Finder](#party-finder)
  - [Profile Viewer](#profile-viewer)
  - [Cloud Sync](#cloud-sync)
  - [SBO Customizer](#sbo-customizer)
  - [General QOL Features](#general-qol-features)
  - [Chunk Cache](#chunk-cache)
  - [Custom Sounds](#custom-sounds)
  - [Themes](#themes)
- [Commands](#commands)
  - [SBO Commands](#sbo-commands)
  - [Party Commands](#party-commands)
- [Keybinds](#keybinds)
- [Configuration](#configuration)
- [Support](#support)

---

## Installation

### Prerequisites

* **Fabric API**: [Download from Modrinth](https://modrinth.com/mod/fabric-api)
* **Fabric Language Kotlin**: SBO is written in Kotlin. [Download from Modrinth](https://modrinth.com/mod/fabric-language-kotlin)
* **Mod Menu** (optional): shows SBO in the mod list. [Download from Modrinth](https://modrinth.com/mod/modmenu)

WeaveUI, HM API and Render Chest are bundled with the SBO jar.

### Step-by-Step Installation

1. **Install Dependencies**
   - Download **Fabric API** and **Fabric Language Kotlin** for your Minecraft version
   - Place the `.jar` files in your `mods` folder

2. **Install SkyblockOverhaul**
   - Download from [Modrinth](https://modrinth.com/mod/skyblock-overhaul) or the [Releases](https://github.com/SkyblockOverhaul/SBO/releases)

3. **Launch the Game**
   - Open SBO with `/sbo`

---

## Features

### Diana Burrows

| Feature | Description |
|---------|-------------|
| **Spade Guess** | Guesses the burrow from the spade ability. Needs Dripping Lava Particles and `/particlequality` set to Extreme for the best accuracy |
| **Curve Spade Guess** (WIP) | Guesses the exact block from the curve of the spade trail |
| **Arrow Guess** | Guesses the next burrow from the arrow direction after digging one |
| **Close Burrow Detection** | Detects nearby burrows from their particles while you hold a spade and marks them as Start, Mob or Treasure |
| **Avoid Dead Mob Hitbox** | While a dead mob still takes your clicks, only the parts of the burrow you can hit past it are highlighted |
| **Sub Guesses** | Shows the other possible arrow guess spots in gray until the guess advances |
| **Chain End Title** | Tells you to use your spade when a chain ends and no guess or burrow is close |
| **Failure Title** | Tells you to use your spade when the arrow guess fails |
| **Chain Ends** | Gives the last burrow of a chain its own color and shows the chain step (like 3/10) |
| **Ongoing Chains Display** | Shows how many chains are running, up to 7 at a time |
| **Spade Guess Optimizer** (WIP) | After a chain, shows the best place near your last burrow to use your spade again. Look For Max Chains shows places across the hub until you have 7 chains |
| **Mute Bugged Spade Sounds** | Stops the bugged music some spades play |

### Waypoints

| Feature | Description |
|---------|-------------|
| **Guess & Burrow Line** | Draws a line to the closest guess or burrow |
| **Rare Mob Line** | Draws a line to rare mob waypoints |
| **Optimal Order Lines** | Draws lines between burrows in the order to do them |
| **Beacon Beam** | Beacon beams for waypoints, hidden when you are close |
| **Colors** | Own colors for closest guess, other guesses, sub guesses, start, mob and treasure burrows, rare mobs and other waypoints |
| **Waypoint Look** | Dynamic or fixed opacity, text opacity, scale and shadow, times dug and a distance cutoff. Look Alike copies the SkyHanni look |
| **Waypoints From Chat** | Creates waypoints from coordinates in chat (`x: 20, y: 60, z: 80`) |
| **Kept Over Restarts** | Burrows, guesses and running chains resume on the same SkyBlock profile with their original 30-minute deadlines. Main and Alpha progress are separate. |
| **Hide Own Waypoints** | Hides waypoints from coordinates or rare mobs you sent yourself |

### Diana Warp

| Feature | Description |
|---------|-------------|
| **Add Warps** | Choose extra warps: Wizard, DA (Dark Auction), Castle, Stonks |
| **Group Nearby Burrows** | The guess line and warp key prefer burrows close together over a single one that is only a little nearer |
| **Chain Ends Last** | Leaves the last burrow of a chain for after the burrows near it |
| **Don't Warp If Close** | No warp if you are within 60 blocks of the target |
| **Warp Block Difference** | Extra blocks a warp has to save before it is used |
| **Ignore Y Level** | Ignores the Y level for the Castle and Wizard warps |
| **Bad Warp Distance** | Prefers good warps over close but slow ones like Crypt |
| **Warp Title** | Shows a title or subtitle when a warp is available |

### Diana Trackers

All trackers move with `/sboguis`.

| Feature | Description |
|---------|-------------|
| **Loot Tracker** | Diana loot with prices and profit, also the playtime |
| **Mob Tracker** | Diana mob kills |
| **Stats Tracker** | Stats like Mobs since Inquisitor and Inquisitors since Chimera |
| **Magic Find Tracker** | Your highest Magic Find for sticks and chimeras |
| **CoA Tracker** | Crown of Avarice tracker, with a session and an event part |
| **Sorting** | Sort the loot, mob and stats lines, also from the sort badge in the inventory |
| **Line Options** | Hide unobtained items, combine LS loot, hide LS stats |
| **Look** | New box look with font, background, opacity and outline options, or the legacy text look (`/sbolegacylook`) |
| **Prices** | Bazaar & AH, NPC for some items, or NPC only (Ironman). Instasell or sell offer for bazaar items |
| **Past Events** | View the trackers of past Diana events with `/sboevents` |
| **AFK Pause** | The trackers pause after 15 seconds without a tracked burrow, mob or drop |
| **Assume All LS** | Assumes loot share on all Kings, Inquisitors and Manticores |

### Diana party profit

Open `/sbopartyprofit` with a Mythic Griffin setup in mind. Select a row to inspect the hourly profit, rare drops, Crown progress and break-even estimates for that party size.

- Enter **solo** burrows per hour for yourself and the average teammate. The mayor tracker can include time in parties. Blank team fields follow your stats. Use effective Tracking and Magic Find, including gear and temporary bonuses, before shurikens.
- **Time per visit** is the digging time lost to a teammate’s call, including travel and waiting. Solo BPH already includes your own kills, so only the change in your kill time counts toward party overhead.
- Turn off a mob to skip its calls yourself. Teammates still respond to all types. Attendance controls how often players visit eligible calls. LS success controls how many of your visits earn loot. Each attempt takes time even if it fails.
- Choose your spade and Erudite bonus. Fish and treasure coins count automatically. Enter any extra coins per own mob before the Crown multiplier. Leveling assumes you replace each full Crown. With leveling off, coins count at face value.

Estimates use tracker prices before taxes. They assume teammates use the same chain length and timing, and visits do not overlap. Missing prices disable the recommendation.

### Loot Announcers

| Feature | Description |
|---------|-------------|
| **Rare Drop Announcer** | Announces relics, shelmets, plushies and remedies in chat |
| **Hilt of Revelations Message** | A drop message for the Hilt, since Hypixel sends none |
| **Loot Screen Announcer** | Big on-screen message for Chimera, Stick and Relic |
| **Crown Of Greed Title** | A title when you drop a Crown of Greed |
| **Loot Party Announcer** | Shares Chimera, Wool, Stinger and Brain Food drops in party chat |
| **Stats Message** | Chat message like "Took 120 Mobs to get a Minos Inquisitor!" |
| **Custom Drop Messages** | Own messages for Chimera, Manti-core, Fateful Stinger, Brain Food, Looting 7 and Shimmering Wool, with placeholders like `{since}` |
| **Medal Clips** | Saves a Medal clip on the drops and achievements you pick, test with `/sbotestmedalclip` |
| **OBS Replay Buffer** | Saves the OBS replay buffer on the drops and achievements you pick, one clip per moment, can run it while the Diana tracker runs. In OBS 28 or newer turn on the WebSocket server (Tools > WebSocket Server Settings), put its password (Show Connect Info there) into WebSocket Password and turn on the replay buffer (Settings > Output > Replay Buffer), then test with `/sbotestobsclip` |
| **Clip Controls in Chat** | Names each OBS clip after the drop and posts [Open], [Folder] and [Delete] in chat (use at your own risk) |

### Rare Mob Features

| Feature | Description |
|---------|-------------|
| **Share Rare-Mob** | Sends rare mob coordinates to party or public chat, per mob |
| **Receive Rare-Mob** | Creates waypoints when someone shares a rare mob, per mob |
| **Scan World for Rare-Mob** | Creates waypoints for rare mobs in loaded chunks |
| **Highlight Rare Mobs** | Glow on King, Manticore, Sphinx and Inquisitor, with a color per mob |
| **Extra Highlight** | Big solid box and a line for your Harpies, Siamese Lynxes, rare mobs or every mob you dug out. With a preview for color, box, line widths and tracers |
| **Hide Siamese Lynx Particles** | Hides the angry particles on the Siamese Lynx you can hit |
| **Fade Players Near Rare Mobs** | Makes other players see-through or hides them close to a rare mob |
| **Hide Damage Near Rare Mobs** | Hides damage numbers right next to a rare mob |
| **Lootshare Display** | Shows above rare mobs whether you hit them enough to lootshare |
| **Lootshare Message** | Party message once you dealt enough damage to lootshare |
| **Lootshare Party Overlay** | Lists who in your party sent the lootshare message |
| **HP Alerts** | Title and sound when a rare mob drops below a set HP |
| **No Shuriken Overlay** | Shows when a rare mob has no shuriken applied |
| **Mythos Mob Infos** | HP and your lootshare status of mythological mobs near you |
| **Spawn Messages** | Messages on Inquisitor, Manticore, King and Sphinx spawn, and on cocoon |
| **Kill Time Message** | How long it took to kill a rare mob you spawned |
| **Sphinx Solver** | Solves the Sphinx questions. The Sphinx Answer key clicks the answer (use at your own risk) |

### Diana Guide

`/sboguide` opens the Diana guide next to your own gear: Magic Find and Tracking sources with prices, attributes, pet rules, loadouts and tips. It shows what you still miss.

### Party Finder

Open it with `/sbopf`. Its settings are inside the party finder window.

| Feature | Description |
|---------|-------------|
| **Party Categories** | Diana, Kuudra and more from the SBO server, each with its own requirements |
| **Auto Invite** | Auto-invites players who meet your requirements |
| **Auto Requeue** | Requeues after a member leaves |
| **Auto Kick** | While your Kuudra party is queued on SBO, kicks players who join through Hypixel's party finder without meeting your requirements (off by default) |
| **Hypixel Party Finder Offer** | After queueing a Kuudra party on Hypixel, queue it on SBO in one click or add requirements first |
| **Buttons in Hypixel Menus** | An SBO Party Finder button in Hypixel's Kuudra party finder, its Select Tier menu and the Critter Safari entry. Right click it to hide these buttons |
| **Party Reminders** | Chat messages for fishing events, dragons, Safari and Scatha when you seem to want a party, at most every 2 days per kind |
| **Blocked Players** | Blocked players can't ask to join your parties and their parties are hidden. Hypixel's `/block add` and `/block remove` change the list too |

### Profile Viewer

`/sbopv [name]` shows the stats and items of a player. `/sbopv party` shows your whole party.

### Cloud Sync

`/sbocloud` syncs your SBO settings and data to the cloud and loads backups.

### SBO Customizer

`/sbocustomizer` changes your name look down to single letters, your logo, colors and player size for supporters, maintainers and moderators. Other SBO users see it in chat, the tab list and above your head.

### General QOL Features

| Feature | Description |
|---------|-------------|
| **Bobber Overlay** | Counts bobbers near you |
| **Legion Overlay** | Counts players near you for the Legion buff |
| **Pickup Log Overlay** | Log of picked up items |
| **Hide Messages** | Hides Diana spam, Autopet, Implosion or Sack messages |
| **Assume Muted** | Sends mod messages only to yourself instead of party chat |
| **Phoenix Announcer** | On-screen alert when you drop a Phoenix pet |
| **Fast AOTV** | Uses the Aspect of the Void faster while you hold right click |
| **Century Cake Reminders** | Chat message and toast on join and every hour while your Magic Find or Tracking cake is missing |
| **Loadout Keybinds** | Keys to equip loadouts and change pages in the `/loadouts` menu |
| **Achievements** | SBO achievements with a pause menu button (`/sboachievements`) |
| **What's New** | New settings are listed at the top of the settings after an update. Disable All New Settings starts them off |
| **Toggle Everything Off** | Turns off all features for a while without losing your settings |

### Chunk Cache

Keeps chunks after the server unloads them and renders them up to your render distance, so arrow guesses see far away. Works in the areas you list (default Hub) or everywhere. It pauses itself while Bobby is enabled.

### Custom Sounds

Open `/sbosounds` to pick a sound and volume for each event. Put your own `.ogg`, `.mp3`, `.wav`, `.au`, `.aif` or `.aiff` files in `config/sbo/sounds/`.

| Group | Events |
|-------|--------|
| Spawns | Inquisitor, Sphinx, King Minos, Manticore, Cocoon, Burrow Found |
| Low HPs | Inquisitor, Sphinx, King Minos, Manticore |
| Drops | Chimera, Brain Food, Looting 7, Manti-Core, Fateful Stinger, Shimmering Wool, Minos Relic, Daedalus Stick, Misc |

### Themes

Colors, font, window size and background blur for all SBO windows.

---

## Commands

### SBO Commands

`/sbohelp` lists them in game.

| Command | Aliases | Description |
|---------|---------|-------------|
| `/sbo` | - | Open the SBO start screen |
| `/sbosettings [category\|search]` | `/sboconfig`, `/sbo settings` | Open the settings |
| `/sbohelp` | - | List all commands |
| `/sboguis` | `/sbomoveguis`, `/sbomove` | Move the overlays |
| `/sboresethudpositions` | - | Reset all overlay positions |
| `/sbopf` | - | Open the Party Finder |
| `/sborequeue` | - | Requeue your party finder party |
| `/sbodequeue` | - | Dequeue your party finder party |
| `/sbocheckparty` | `/sbocheckp`, `/sbocp` | Check your party members |
| `/sbopv [name\|party]` | `/spv`, `/sboprofileviewer`, `/sbocheck`, `/sboc` | Open the profile viewer |
| `/sboguide` | - | Open the Diana guide |
| `/sboevents` | `/sbopastevents`, `/sbopevents`, `/sbopde` | View past Diana events |
| `/sboachievements` | - | Open the achievements |
| `/sbobacktrackachievements` | - | Unlock achievements you already earned |
| `/sboresetachievements` | `/sbolockachievements` | Reset all achievements (asks first) |
| `/sboclearburrows` | `/sbocb` | Clear all burrow waypoints |
| `/sborecoverchains` | | Review Diana progress saved before profile confirmation. Only recover entries you recognize on the current profile. Original expiry times still apply. |
| `/sbodc <mf> <griffinrarity>` | `/sbodropchances` | Diana drop chances |
| `/sboshuriken [mf] [griffinrarity] [cost]` | | Rare Diana mob profit and break-even per shuriken. Defaults to 250 MF, Mythic and tracker prices. Use Legendary or Mythic and an optional whole-coin cost. |
| `/sbosc <tracking>` | `/sbospawnchances` | Weighted Mythic spawn chances per mob, including decimal Tracking |
| `/sbopartyprofit` | | Compare solo and parties of 2–6 with editable stats, timing, gear and lootshare filters. |
| `/sbopartycommands` | `/sbopcom` | List the Diana party commands |
| `/sboresetsession` | - | Reset the Diana session tracker |
| `/sboresetmayortracker` | - | Reset the mayor tracker |
| `/sboresetstatstracker` | - | Reset the stats tracker |
| `/sboreloadstats` | - | Reload the stats from the data file |
| `/sbolegacylook <yes\|no>` | - | Switch all trackers to the legacy look or keep the new one |
| `/sboresetcoasession` | - | Reset the CoA session tracker |
| `/sboresetcoaevent` | - | Reset the CoA event tracker |
| `/sboresetarchfiendsession` | - | Reset the Archfiend Helmet session tracker |
| `/sboresetarchfiendyear` | - | Reset the Archfiend Helmet year tracker |
| `/sbosounds` | - | Open the custom sounds window |
| `/sbotestmedalclip [drop\|all]` | `/sbomedaltest` | Test Medal clip saving |
| `/sbotestobsclip` | - | Test saving the OBS replay buffer |
| `/sbocloud` | - | Open Cloud Sync |
| `/sbocustomizer` | - | Open the SBO Customizer |
| `/sboinforeport` | - | Send your SBO settings and mods that break SBO features to the SBO team |
| `/sboKey [key]` | `/sbokey` | Set your SBO key |
| `/sboClearKey` | - | Clear your SBO key |

### Party Commands

Turn them on in the **Party Commands** settings. Use them in party chat.

| Command | Description |
|---------|-------------|
| `!w` / `!warp` | Warp the party |
| `!allinv` / `!allinvite` | Turn on all invite |
| `!transfer [player]` | Transfer the party (to the sender if no player is given) |
| `!promote [player]` / `!demote [player]` | Promote or demote a member |
| `!carrot` | Ask for a carrot |
| `!time` | Send your time |
| `!tps` | Send the server TPS |
| `!version` | Send your SBO and Minecraft version |
| `!q` | Send whether the party is in the Party Finder queue (party leader only) |
| `!role <role>` | Change your role in a Party Finder party (the leader needs SBO) |
| `!help` | List the Diana party commands in your own chat |

Diana party commands (need the Diana tracker):

| Command | Description |
|---------|-------------|
| `!chim`, `!chimls`, `!stick`, `!relic`, `!feathers` | Drop counts |
| `!inq`, `!king` (and `ls` variants like `!inqls`) | Rare mob counts |
| `!profit`, `!playtime`, `!mobs`, `!burrows`, `!mf` | Event stats |
| `!stats <playername>` | Stats of a player |
| `!since <chim\|chimls\|relic\|stick\|inq\|king\|manti\|core\|corels\|wool\|woolls>` | Mobs since the last drop or spawn |

---

## Keybinds

Set them in the **Keybinds** category of the SBO settings. All are unbound by default.

| Keybind | Description |
|---------|-------------|
| **Guess Warp** | Warp to the closest warp to your guess or burrow |
| **Rare Mob Warp** | Warp to the closest warp to the last shared rare mob |
| **General Warp** | Warp to the rare mob if there is one, otherwise to the guess |
| **Send Coordinates** | Send your coordinates in chat |
| **Sphinx Answer** | Click the correct Sphinx answer (use at your own risk) |
| **Clear Rare Mob and World Waypoints** | Remove every rare mob and world waypoint |
| **Diana Guide** | Open the Diana guide |
| **Loadout keys** | Next page, previous page and loadouts 1 to 12 in the `/loadouts` menu |

---

## Configuration

- **Config Location**: `config/sbo/`, settings and themes there are the same for every Minecraft account
- **Account Data**: `config/sbo/<account UUID>/`, trackers and the rest of the data of each Minecraft account
- **Sounds Folder**: `config/sbo/sounds/`
- **Old Files**: `config/sbo/migration-backups/`, the files of older SBO versions as a zip, with a README on how to go back
- **Overlays**: move them with `/sboguis`, they snap to the screen center and to each other (S), G shows a grid, B turns the blur of the world behind off, hold Alt or turn snapping off with S to place them freely

All settings are in:
- `/sbo` or `/sbosettings`
- Mod Menu → SBO

---

## Support

For help, bug reports, or feature requests, please join our [Discord](https://discord.gg/QvM6b9jsJD).

---

This mod is actively maintained. Feedback and contributions are welcome, see [CONTRIBUTING.md](CONTRIBUTING.md).

---
