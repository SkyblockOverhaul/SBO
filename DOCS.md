# SkyblockOverhaul Developer Documentation

This document covers the technical details of SBO's internal systems.

---

## Table of Contents

- [Modules](#modules)
- [Event System](#event-system)
  - [@SboEvent Annotation](#sboevent-annotation)
  - [Event Categories](#event-categories)
  - [Creating Custom Events](#creating-custom-events)
  - [Manual Registration](#manual-registration)
- [Helper Functions](#helper-functions)
  - [Register](#register)
  - [Chat](#chat)
  - [World](#world)
  - [Player](#player)
  - [Other Utilities](#other-utilities)
  - [HTTP](#http)
- [Settings](#settings)
- [Mixins](#mixins)
- [Common Code](#common-code)
- [Common Patterns](#common-patterns)

---

## Modules

A feature is an `object` with `@SboModule` and a function `init()`. SBO calls `init()` of every module once at startup. A new feature needs no line in `SBOKotlin.kt`.

```kotlin
import net.sbo.mod.utils.events.annotations.SboModule

@SboModule
object MyFeature {
    fun init() {
        Register.command("sbomyfeature") { /* ... */ }
        Register.onTick(20) { /* ... */ }
    }
}
```

- Startup order in `SBOKotlin.onInitializeClient()`: `TimeUtil`, `DataManager`, the event bus, then all modules.
- Modules run in the order of their full class names. A module must not depend on another module having run.
- Use `init()` for commands, tick tasks and callbacks. Do not do this in a Kotlin `init {}` block, which runs whenever the object is first touched.
- The KSP processor that handles `@SboEvent` also collects `@SboModule`. It fails the build if the class is no `object` or has no `init()` that is not private.

---

## Event System

SBO uses its own event bus. Listeners are registered at compile time by a KSP processor (`event-processor/`).

### @SboEvent Annotation

The `@SboEvent` annotation registers an event listener at compile time.

```kotlin
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.game.ChatMessageEvent

object MyFeature {
    @SboEvent
    fun onChatMessage(event: ChatMessageEvent) {
        // Handle the event
    }
}
```

#### Priority

Control execution order with priority:

```kotlin
@SboEvent(SboEvent.Priority.HIGH)   // Runs first
@SboEvent(SboEvent.Priority.NORMAL) // Default
@SboEvent(SboEvent.Priority.LOW)    // Runs last
```

#### Requirements

- Must be inside an `object` or `companion object`
- Must have exactly one parameter (the event type)

---

### Event Categories

All events are in `net.sbo.mod.utils.events.impl`.

| Package | Description | Available Events |
|---------|-------------|------------------|
| `impl.entity` | Entity events | `DianaMobDeathEvent`, `EntityHitEvent`, `EntityLoadEvent`, `EntityUnloadEvent` |
| `impl.game` | Game state events | `ChatMessageEvent`, `ChatMessageAllowEvent`, `DisconnectEvent`, `GameCloseEvent`, `InventorySlotUpdateEvent`, `ItemDropEvent`, `PlaySoundEvent`, `PlayerInteractEvent`, `SentCommandEvent`, `SentMessageEvent`, `StartAttackingEvent`, `TickEvent`, `WorldChangeEvent` |
| `impl.guis` | GUI events | `GuiCloseEvent`, `GuiContentRenderEvent`, `GuiKeyEvent`, `GuiMouseClickAfter`, `GuiMouseClickBefore`, `GuiOpenEvent`, `GuiPostRenderEvent`, `GuiRenderEvent` |
| `impl.packets` | Received packets | `LoginReceiveEvent`, `ParticleReceiveEvent`, `SetTimeReceiveEvent` |
| `impl.partyfinder` | Party finder events | `PartyFinderOpenEvent`, `PartyFinderRefreshListEvent` |
| `impl.diana` | Diana events | `BurrowDugEvent` |
| `impl.render` | World rendering | `RenderEvent` |

---

### Creating Custom Events

#### 1. Define the Event Class

```kotlin
package net.sbo.mod.utils.events.impl.game

data class MyCustomEvent(
    val playerName: String,
    val message: String,
)
```

#### 2. Emit the Event

```kotlin
import net.sbo.mod.utils.events.SBOEvent

SBOEvent.emit(MyCustomEvent("Player123", "Hello world!"))
```

#### 3. Listen to the Event

```kotlin
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.game.MyCustomEvent

object MyListener {
    @SboEvent
    fun onMyCustomEvent(event: MyCustomEvent) {
        // ...
    }
}
```

---

### Manual Registration

If you can't use `@SboEvent` (e.g. a listener that only lives for a while):

```kotlin
import net.sbo.mod.utils.events.SBOEvent

// Register with the class
val unregister = SBOEvent.on(MyEvent::class) { event ->
    // ...
}

// Or the reified version, with an optional priority
val unregister = SBOEvent.on<MyEvent>(SboEvent.Priority.HIGH) { event ->
    // ...
}

// Unregister when done
unregister()
```

---

## Helper Functions

### Register

Located: `net.sbo.mod.utils.events.Register`

#### Register.command

Registers a client command. The action gets the arguments as `Array<String>`.

```kotlin
// Simple command
Register.command("mycommand") { args ->
    // ...
}

// With aliases
Register.command("mycommand", "myalias", "mc") { args ->
    if (args.isNotEmpty()) {
        // args[0] is the first word after the command
    }
}

// argName shows as [<argName>] in the hint above chat, completions gets the words typed before
Register.command("sbolegacylook", argName = "yes|no", completions = { if (it.isEmpty()) listOf("yes", "no") else emptyList() }) { args ->
    // ...
}
```

#### Register.onTick

Runs code every N ticks. The action gets a function that unregisters it.

```kotlin
// Run every 20 ticks (1 second)
Register.onTick(20) { unregister ->
    if (someCondition) {
        unregister()
    }
}
```

#### Register.onChatMessage

Listens to chat messages that match a `Regex`. With `noFormatting = true` the color codes are stripped before matching.

```kotlin
Register.onChatMessage(Regex("^Diana (.*)$"), noFormatting = true) { message, match ->
    val rest = match.groupValues[1]
}
```

#### Register.onChatMessageCancelable

Listens to chat messages that match a `Pattern`. **Return `false` to cancel the message**, `true` to keep it.

```kotlin
Register.onChatMessageCancelable(Pattern.compile("^spammy.*$"), noFormatting = true) { message, matcher ->
    false
}
```

---

### Chat

Located: `net.sbo.mod.utils.chat.Chat`

```kotlin
import net.sbo.mod.utils.chat.Chat

// Message only you see (String with § color codes, or a Component)
Chat.chat("§6This is gold text!")
Chat.chat(Component.literal("A component"))

// Message to party chat if possible, otherwise only to you
Chat.pc("Message to party")

// Message to the server chat (queued)
Chat.say("Hello")

// Run a command, without the leading slash
Chat.command("warp hub")

// Clickable message
Chat.clickableChat("§eClick me", "§7Hover text") { /* on click */ }
```

---

### World

Located: `net.sbo.mod.utils.game.World`

```kotlin
import net.sbo.mod.utils.game.World

if (World.isInSkyblock()) {
    // ...
}

// Current area name, as in the tab list
val worldName = World.getWorld()

val inHub = World.isInHub()
```

---

### Player

Located: `net.sbo.mod.utils.Player`

```kotlin
import net.sbo.mod.utils.Player
import net.sbo.mod.SBOKotlin.mc

// Last known position as SboVec (SboVec.ZERO without a player)
val pos = Player.getLastPosition()
val x = pos.x

// Minecraft player
val player = mc.player
```

---

### Other Utilities

```kotlin
import net.sbo.mod.utils.game.ScoreBoard
import net.sbo.mod.utils.game.InventoryUtils
import net.sbo.mod.utils.math.NumberUtil
import net.sbo.mod.utils.game.ServerStats

// Purse from the scoreboard
val purse = ScoreBoard.getPurse()

// Player inventory items
val inventory = InventoryUtils.readPlayerInv()

// Format numbers
val formatted = NumberUtil.formatNumber(1000000, true)

// Server TPS as text
val tps = ServerStats.getTpsString()
```

Use `TimeUtil.currentTimeMillis()` (`net.sbo.mod.utils.time`) instead of `System.currentTimeMillis()`, detekt checks it.

---

### HTTP

Located: `net.sbo.mod.utils.http.Http`

```kotlin
import net.sbo.mod.utils.http.Http

// GET request
Http.sendGetRequest("https://api.example.com/data")
    .result { response ->
        val body = response.body?.string()
    }
    .error { exception ->
        // ...
    }

// POST request
Http.sendPostRequest("https://api.example.com/post", "application/json", "{}")
    .result { response ->
        if (response.isSuccessful) {
            // response.code, response.message
        }
    }
```

Calls to the SBO backend go through `SboApi` in the same package.

---

## Settings

Settings use SBO's own config framework in `net.sbo.mod.config`. The categories are in `net.sbo.mod.settings.categories`.

### Basic Setting

```kotlin
import net.sbo.mod.config.Category

object MySettings : Category("My Settings") {
    override val description = "What this category is for."

    init {
        sub {
            this.title = "My Sub"
        }
    }

    var myBoolean by boolean(false) {
        this.name = literal("My Boolean")
        this.since = "0.8.1"
        this.description = literal("Description here")
    }

    var myInt by int(10) {
        this.range = 0..100
        this.slider = true
        this.name = literal("My Integer")
    }

    var myText by string("default") {
        this.name = literal("My Text")
    }
}
```

Other types: `long`, `float`, `double`, `color`, `keybind`, `choice`, `strings`, `option` (one enum constant), `options` (a set of enum constants) and `button`.

Every new setting needs `since` set to the version it first ships in, so What's New lists it.

### Register in Settings

In `Settings.kt`:

```kotlin
category(MySettings)
```

Renamed or moved settings need a step in `SettingsMigration.kt`.

---

## Mixins

Mixins are Java classes in `src/main/java/net/sbo/mod/mixin/`. The mixin config is `src/main/resources/sbo.mixins.json`.

### Adding a New Mixin

1. Create the mixin class in that package:
   ```java
   package net.sbo.mod.mixin;

   @Mixin(Gui.class)
   final class MyMixin {
       // ...
   }
   ```

2. There is no need to add the mixin to `sbo.mixins.json`. `SBOMixinPlugin` finds all mixins in the package.

---

## Common Code

A Kotlin file marked with `@file:CommonCode` uses no Minecraft or Fabric classes. The `:sbo-common` project compiles these files once and the version projects use that jar. A marked file that imports Minecraft fails the common build.

```kotlin
@file:CommonCode

package net.sbo.mod.utils.math
```

---

## Common Patterns

### Feature Toggle Pattern

```kotlin
object MyFeature {
    @SboEvent
    fun onTick(event: TickEvent) {
        if (!MySettings.myBoolean) return
        // Feature code
    }
}
```

### GUI State Management

```kotlin
object MyGUIState {
    var instance: MyGUI? = null

    @SboEvent
    fun onGuiOpen(event: GuiOpenEvent) {
        instance = event.screen as? MyGUI
    }

    @SboEvent
    fun onGuiClose(event: GuiCloseEvent) {
        instance = null
    }
}
```

### Cleanup on Disconnect

```kotlin
object MyFeature {
    @SboEvent
    fun onDisconnect(event: DisconnectEvent) {
        MyFeatureState.reset()
    }
}
```
