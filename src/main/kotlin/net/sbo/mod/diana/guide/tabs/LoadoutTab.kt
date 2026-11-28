package net.sbo.mod.diana.guide.tabs

import net.minecraft.world.item.ItemStack
import net.sbo.guilib.core.dom.component
import net.sbo.guilib.core.dsl.NodeBuilder
import net.sbo.guilib.core.dsl.b
import net.sbo.guilib.core.dsl.button
import net.sbo.guilib.core.dsl.div
import net.sbo.guilib.core.dsl.item
import net.sbo.guilib.core.dsl.scroll
import net.sbo.guilib.core.dsl.span
import net.sbo.guilib.core.dsl.tooltip
import net.sbo.mod.SBOKotlin.mc
import net.sbo.mod.diana.guide.DianaGuide
import net.sbo.mod.diana.guide.GearScan
import net.sbo.mod.diana.guide.GuideApi
import net.sbo.mod.diana.guide.GuideData
import net.sbo.mod.diana.guide.GuideEnchant
import net.sbo.mod.diana.guide.GuideGui
import net.sbo.mod.diana.guide.GuideSlot
import net.sbo.mod.diana.guide.PathDetail
import net.sbo.mod.diana.guide.ScannedSlot
import net.sbo.mod.diana.guide.SlotState
import net.sbo.mod.diana.guide.attributes.AttributeShopping
import net.sbo.mod.diana.guide.attributes.attrRows
import net.sbo.mod.diana.guide.menus.MenuGuide
import net.sbo.mod.utils.game.ItemLookup
import net.sbo.mod.utils.game.ItemPrices

private val ROMAN = listOf("", "I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X")

private fun roman(level: Int): String = ROMAN.getOrNull(level) ?: level.toString()

/** The picked slot is kept between openings of the window. The player comes back to the item they looked at. */
private var picked: String? = null

/**
 * The Loadout tab. The guide items are shown as inventory slots and the picked one is explained on the right.
 * The guide path is under it. Owned items show the own stack of the player with its tooltip. Missing ones show a faded
 * icon in a red slot.
 */
internal fun NodeBuilder.loadoutTab(guide: DianaGuide, scanned: List<ScannedSlot>, owned: Set<String>?) {
    LoadoutView(LoadoutProps(guide, scanned, owned))
}

internal data class LoadoutProps(val guide: DianaGuide, val scanned: List<ScannedSlot>, val owned: Set<String>?)

private val LoadoutView = component<LoadoutProps>("DianaLoadout") { (guide, scanned, owned) ->
    var selected by useState(picked ?: (scanned.firstOrNull { it.state == SlotState.MISSING } ?: scanned.first()).slot.key)
    val shown = scanned.firstOrNull { it.slot.key == selected } ?: scanned.first()
    val next = scanned.firstOrNull { it.state == SlotState.MISSING }
    val step = pathStep(guide, scanned, owned)
    var clickedStep by useState<Int?>(null)
    val openStep = clickedStep ?: step.coerceAtMost(guide.path.steps.size - 1)

    div(className = "dg-loadout") {
        div(className = "dg-inv") {
            listOf("Armor" to true, "Equipment" to true, "Pets" to false, "Hotbar" to false).forEach { (group, column) ->
                div(className = if (column) "dg-inv-group" else "dg-inv-group wide", key = group) {
                    div(className = "dg-slots-label") { +group.uppercase() }
                    div(className = if (column) "dg-slots col" else "dg-slots") {
                        scanned.filter { it.slot.group == group }.forEach { s ->
                            slotButton(s, s.slot.key == selected) {
                                selected = s.slot.key
                                picked = s.slot.key
                            }
                        }
                    }
                }
            }
            setupSummary(scanned, next)
            div(className = "dg-inv-legend") {
                div { +"Faded = missing. Click a slot for details." }
                div { +"Only worn and inventory items count." }
            }
        }

        div(className = "dg-side") {
            detail(shown)
            div(className = "dg-track") {
                guide.path.steps.forEachIndexed { i, entry ->
                    val state = when {
                        i < step -> " done"
                        i == step -> " now"
                        else -> ""
                    }
                    val open = if (i == openStep) " open" else ""
                    div(className = "dg-track-step$state$open", key = "step$i", onClick = { clickedStep = if (i == step) null else i }) {
                        b { +"Step ${i + 1}" }
                        div { +entry.title }
                    }
                }
            }
            guide.path.steps.getOrNull(openStep)?.let { entry ->
                scroll(className = "dg-step-detail guilib-autohide", key = "detail$openStep") {
                    val (tasks, tips) = entry.details.partition { it.checked }
                    tasks.forEach { line ->
                        val done = detailDone(guide, line, scanned, owned)
                        div(className = "dg-step-item" + if (done) " done" else "", key = line.text) {
                            span(className = "dg-step-dot") { +if (done) "✓" else "○" }
                            span(className = "dg-step-text") { +line.text }
                        }
                    }
                    if (tips.isNotEmpty()) {
                        div(className = "dg-step-tips", key = "tips") { +"Tips" }
                        tips.forEach { line ->
                            div(className = "dg-step-item tip", key = line.text) {
                                span(className = "dg-step-dot") { +"-" }
                                span(className = "dg-step-text") { +line.text }
                            }
                        }
                    }
                }
            }
            div(className = "dg-goal", title = "The goal once every step is done") {
                span(className = "dg-goal-label") { +"Goal " }
                +guide.path.goal
            }
        }
    }
}

private fun NodeBuilder.slotButton(s: ScannedSlot, active: Boolean, onClick: () -> Unit) {
    val state = s.state.name.lowercase()
    button(
        className = "dg-slot $state" + if (active) " active" else "",
        key = s.slot.key,
        title = "${s.slot.name}, ${stateWord(s.state)}",
        onClick = { onClick() }
    ) {
        icon(s)?.let { item(it, className = "dg-slot-icon", decorations = false, tooltip = s.stack != null) }
        (s.heldItem ?: s.slot.badge)?.let { key -> GuideData.icon(key)?.let { item(it, className = "dg-slot-badge", decorations = false) } }
        if (s.state != SlotState.HAVE) div(className = "dg-dim")
        span(className = "dg-slot-mark $state") {
            +when (s.state) {
                SlotState.HAVE -> "✓"
                SlotState.MISSING -> "+"
                SlotState.UNKNOWN -> "?"
            }
        }
    }
}

private fun icon(s: ScannedSlot): ItemStack? {
    if (mc.level == null) return null
    return s.stack ?: GuideData.icon(s.slot.icon)
}

/**
 * How much of the guide setup the player has: items, enchants, upgrades and the next missing item. Enchants and upgrades
 * count over every slot. Those of a missing item count as not done yet.
 */
private fun NodeBuilder.setupSummary(scanned: List<ScannedSlot>, next: ScannedSlot?) {
    val have = scanned.count { it.state == SlotState.HAVE }
    val wanted = scanned.flatMap { s -> s.slot.enchants.map { s to it } }
    val enchanted = wanted.count { (s, enchant) ->
        s.state == SlotState.HAVE && (s.enchants?.get(enchant.id) ?: 0) >= (enchant.level ?: 1)
    }
    div(className = "dg-inv-summary") {
        div(className = "dg-inv-stat") {
            span(className = "dg-inv-stat-name") { +"Items" }
            span(className = "dg-inv-stat-value" + if (have == scanned.size) " done" else "") { +"$have of ${scanned.size}" }
        }
        val enchantsLeft = wanted.filter { (s, enchant) ->
            s.state != SlotState.HAVE || (s.enchants?.get(enchant.id) ?: 0) < (enchant.level ?: 1)
        }.map { it.first }
        if (wanted.isNotEmpty()) missingHover("enchants", enchantsLeft) {
            div(className = "dg-inv-stat") {
                span(className = "dg-inv-stat-name") { +"Item enchants" }
                span(className = "dg-inv-stat-value" + if (enchanted == wanted.size) " done" else "") { +"$enchanted of ${wanted.size}" }
            }
        }
        val upgrades = scanned.flatMap { s -> upgradeList(s).map { s to it } }
        val upgradesLeft = upgrades.filter { (s, u) -> s.state != SlotState.HAVE || !u.done }.map { it.first }
        if (upgrades.isNotEmpty()) missingHover("upgrades", upgradesLeft) {
            val done = upgrades.size - upgradesLeft.size
            div(className = "dg-inv-stat") {
                span(className = "dg-inv-stat-name") { +"Item upgrades" }
                span(className = "dg-inv-stat-value" + if (done == upgrades.size) " done" else "") { +"$done of ${upgrades.size}" }
            }
        }
        div(className = "dg-inv-stat") {
            span(className = "dg-inv-stat-name") { +"Next upgrade" }
            span(className = "dg-inv-stat-value" + if (next == null) " done" else "") { +(next?.slot?.name ?: "Setup complete") }
        }
    }
}

private fun NodeBuilder.detail(s: ScannedSlot) {
    val slot = s.slot
    div(className = "dg-detail") {
        div(className = "dg-detail-top") {
            icon(s)?.let { stack ->
                div(className = "dg-detail-icon") {
                    item(stack, className = "dg-detail-item", decorations = false, tooltip = s.stack != null)
                    if (s.state != SlotState.HAVE) div(className = "dg-dim")
                }
            }
            div {
                div(className = "dg-detail-name dg-r-${rarity(s)}") { +slot.name }
                gainsLine(s)
            }
        }
        s.note?.let { div(className = "dg-detail-note") { +it } }
        slot.why?.let { div(className = "dg-detail-why") { +it } }
        enchants(s)
        upgrades(s)
    }
}

/** Type, state, what the item gives, its price and the Buy button in one line under the name. */
private fun NodeBuilder.gainsLine(s: ScannedSlot) {
    val slot = s.slot
    val price = slot.priceId?.takeIf { s.state == SlotState.MISSING }?.let { id ->
        ItemPrices.getItemPrice(id).takeIf { it > 0 }?.let { ItemPrices.getItemPriceFormatted(id) }
    }
    val gains = slot.gains.mapIndexed { i, gain -> if (i == 0 && s.magicFind != null) "+${s.magicFind} MF" else gain }
    val buyId = slot.priceId?.takeIf { s.state == SlotState.MISSING && GearScan.onSkyblock() }
    div(className = "dg-detail-type") {
        +slot.type
        chip(s.state)
        gains.forEach { span(className = "dg-gain", key = it) { +it } }
        price?.let { span(className = "dg-gain cost") { +"$it coins" } }
        buyId?.let { id ->
            val term = slot.buy ?: slot.name
            val command = if (ItemPrices.onBazaar(id)) "bz $term" else "ahs $term"
            button(
                className = "dg-buy-button",
                title = if (command.startsWith("bz ")) "Search it on the bazaar" else "Search it on the auction house",
                onClick = { MenuGuide.follow(command) { GuideGui.open("loadout") } }
            ) { +"Buy ›" }
        }
    }
}

/**
 * The hover of a summary line: each item that still misses some of its [what] with how many. An item the player does
 * not own yet says so instead. [left] has one entry per missing enchant or upgrade.
 */
private fun NodeBuilder.missingHover(what: String, left: List<ScannedSlot>, anchor: NodeBuilder.() -> Unit) {
    tooltip(content = {
        div(className = "dg-bd-title") { +if (left.isEmpty()) "All $what done" else "Items missing $what" }
        left.groupingBy { it }.eachCount().forEach { (s, count) ->
            div(className = "dg-bd-row", key = s.slot.name) {
                span(className = "dg-bd-name") { +s.slot.name }
                span(className = "dg-bd-value") { +if (s.state == SlotState.HAVE) "$count missing" else "not owned" }
            }
        }
    }, placement = "left", className = "dg-bd", children = anchor)
}

/**
 * One upgrade the guide wants on the item of a slot besides the enchants.
 *
 * @property now what the owned item has instead like its other reforge. Null when it has nothing
 * @property hint how to pick, shown on hover
 */
private class Upgrade(val name: String, val done: Boolean, val now: String? = null, val hint: String? = null)

/** The reforge, recombobulator and power scroll the guide wants on the item of [s]. */
private fun upgradeList(s: ScannedSlot): List<Upgrade> {
    val slot = s.slot
    val has = s.upgrades
    return listOfNotNull(
        reforgeLabel(slot)?.let { label ->
            val names = slot.reforge.orEmpty().split("|").map { it.trim() }
            val done = has != null && names.any(has::hasReforge)
            val now = has?.reforge?.takeIf { !done }?.replaceFirstChar(Char::uppercase)
            Upgrade(label, done, now, slot.reforgeHint)
        },
        Upgrade("Recombobulated", has?.recomb == true).takeIf { slot.recomb },
        slot.scroll?.let { id -> Upgrade(itemName(id), has?.scroll == id, has?.scroll?.takeIf { it != id }?.let(::itemName)) },
        slot.fragged?.let { id -> Upgrade(FRAGGED, s.stack?.let { ItemLookup(it).sbId } == id, null, slot.fraggedHint) }
    )
}

/** The reforge the slot wants like "Ancient reforge" or "Strengthened or Menacing reforge". Null when any is fine. */
private fun reforgeLabel(slot: GuideSlot): String? =
    slot.reforge?.split("|")?.joinToString(" or ") { it.trim() }?.let { "$it reforge" }

private const val FRAGGED = "Fragged"

private val RARITIES = listOf("common", "uncommon", "rare", "epic", "legendary", "mythic", "divine")

/** The rarity of the slot item, one higher when the owned item is recombobulated. */
private fun rarity(s: ScannedSlot): String {
    val base = s.slot.rarity
    if (s.state != SlotState.HAVE || s.upgrades?.recomb != true) return base
    return RARITIES.getOrNull(RARITIES.indexOf(base) + 1)?.takeIf { RARITIES.indexOf(base) >= 0 } ?: base
}

/** An item id like "SAPPHIRE_POWER_SCROLL" as "Sapphire Power Scroll". */
private fun itemName(id: String): String = id.lowercase().split('_').joinToString(" ") { it.replaceFirstChar(Char::uppercase) }

/** The upgrades of the slot like the enchants: had or missing on an owned item, to apply on a missing one. */
private fun NodeBuilder.upgrades(s: ScannedSlot) {
    val list = upgradeList(s)
    if (list.isEmpty()) return
    val owned = s.state == SlotState.HAVE && s.upgrades != null
    div(className = "dg-ench") {
        listHead("Upgrades", s, if (owned) "${list.count { it.done }}/${list.size}" else null)
        list.forEach { u ->
            val state = when {
                !owned -> ""
                u.done -> "have"
                else -> "missing"
            }
            span(className = "dg-ench-chip" + if (state.isNotEmpty()) " $state" else "", key = u.name, title = u.hint) {
                when (state) {
                    "have" -> span(className = "dg-ench-mark have") { +"✓" }
                    "missing" -> span(className = "dg-ench-mark missing") { +"+" }
                }
                +u.name
                u.now?.takeIf { owned }?.let { span(className = "dg-ench-level") { +" (rn $it)" } }
            }
        }
    }
}

/** The label in front of the enchant or upgrade chips with how many are done, "?" while unknown or "to apply". */
private fun NodeBuilder.listHead(label: String, s: ScannedSlot, count: String?) {
    b(className = "dg-ench-label") { +label }
    span(className = "dg-ench-count", title = if (s.state == SlotState.UNKNOWN) "Unknown until the item is read" else null) {
        +(count ?: if (s.state == SlotState.UNKNOWN) "?" else "to apply")
    }
}

private fun NodeBuilder.chip(state: SlotState) {
    span(className = "dg-chip ${state.name.lowercase()}") {
        +when (state) {
            SlotState.HAVE -> "✓ Have"
            SlotState.MISSING -> "Missing"
            SlotState.UNKNOWN -> "? Unknown"
        }
    }
}

private fun stateWord(state: SlotState): String = when (state) {
    SlotState.HAVE -> "you have it"
    SlotState.MISSING -> "missing"
    SlotState.UNKNOWN -> "unknown"
}

/**
 * The guide enchants of the slot. On an owned item each one is had or too low or missing. On a missing item they are
 * the ones to apply. An enchant without a guide level counts at any level.
 */
private fun NodeBuilder.enchants(s: ScannedSlot) {
    val list = s.slot.enchants
    if (list.isEmpty()) return
    val owned = s.state == SlotState.HAVE && s.enchants != null
    var done = 0
    val states = list.map { e ->
        val has = s.enchants?.get(e.id)
        val state = when {
            !owned -> ""
            has == null -> "missing"
            e.level != null && has < e.level -> "low"
            else -> "have"
        }
        if (state == "have") done++
        Triple(e, has, state)
    }
    div(className = "dg-ench") {
        listHead("Enchants", s, if (owned) "$done/${list.size}" else null)
        states.forEach { (e, has, state) ->
            val buyable = state != "have" && GearScan.onSkyblock()
            val className = "dg-ench-chip" + (if (e.ultimate) " ult" else "") + (if (state.isNotEmpty()) " $state" else "") +
                (if (buyable) " buy" else "")
            val level = when {
                state == "low" && has != null && e.level != null -> "${roman(has)} → ${roman(e.level)}"
                e.level != null -> roman(e.level)
                else -> ""
            }
            span(
                className = className,
                key = e.id,
                title = if (buyable) "Search the bazaar for ${e.buy ?: e.name}" else null,
                onClick = if (buyable) ({ buyEnchant(e) }) else null
            ) {
                when (state) {
                    "have" -> span(className = "dg-ench-mark have") { +"✓" }
                    "missing" -> span(className = "dg-ench-mark missing") { +"+" }
                    "low" -> span(className = "dg-ench-mark low") { +"↑" }
                }
                +e.name
                if (level.isNotEmpty()) span(className = "dg-ench-level") { +" $level" }
            }
        }
    }
    s.slot.enchantsNote?.let { div(className = "dg-ench-note") { +it } }
}

/** Closes the guide and searches the bazaar for [e]. Closing the bazaar opens the Loadout tab again on the same slot. */
private fun buyEnchant(e: GuideEnchant) {
    MenuGuide.follow("bz ${e.buy ?: e.name}") { GuideGui.open("loadout") }
}

/** Whether the check of a progression line passes. All its parts have to pass. */
private fun detailDone(guide: DianaGuide, line: PathDetail, scanned: List<ScannedSlot>, owned: Set<String>?): Boolean {
    fun has(key: String) = scanned.firstOrNull { it.slot.key == key }?.state == SlotState.HAVE
    fun upgrade(key: String, name: (ScannedSlot) -> String?): Boolean {
        val s = scanned.firstOrNull { it.slot.key == key } ?: return false
        val wanted = name(s) ?: return true
        return s.state == SlotState.HAVE && upgradeList(s).firstOrNull { it.name == wanted }?.done == true
    }
    val enchant = line.enchant?.split(":")?.takeIf { it.size == 3 }
    return line.slots.all(::has) &&
        (line.items.isEmpty() || owned?.let { ids -> line.items.any { it in ids } } == true) &&
        (line.magicalPower == null || (GuideApi.magicalPower ?: 0) >= line.magicalPower) &&
        (enchant == null || (scanned.firstOrNull { it.slot.key == enchant[0] }?.enchants?.get(enchant[1]) ?: 0) >= (enchant[2].toIntOrNull() ?: 1)) &&
        (line.attributes == null || attrRows(guide, AttributeShopping.profileLevels).all { it.maxed }) &&
        (!line.magicFind || magicFindDone(guide, scanned, owned)) &&
        line.reforge.all { key -> upgrade(key) { s -> reforgeLabel(s.slot) } } &&
        line.recomb.all { key -> upgrade(key) { s -> "Recombobulated".takeIf { s.slot.recomb } } } &&
        line.scroll.all { key -> upgrade(key) { s -> s.slot.scroll?.let(::itemName) } } &&
        line.fragged.all { key -> upgrade(key) { s -> FRAGGED.takeIf { s.slot.fragged != null } } } &&
        line.enchants.all { key ->
            val s = scanned.firstOrNull { it.slot.key == key } ?: return@all true
            s.state == SlotState.HAVE && s.slot.enchants.all { e -> (s.enchants?.get(e.id) ?: 0) >= (e.level ?: 1) }
        }
}

/** Every Magic Find source of the guide that always counts is there. */
private fun magicFindDone(guide: DianaGuide, scanned: List<ScannedSlot>, owned: Set<String>?): Boolean =
    mfRows(MAGIC_FIND, guide, scanned, owned).filter { it.group != "Only sometimes" && it.group != "Other sources in /stats" }
        .all { it.state == MfState.HAVE }

/**
 * The first step of the progression that is not done. A step is done when every line with a check passes, the same
 * checks that strike the lines through. The steps go in order, so a later step never counts before an earlier one.
 * The last step also needs every item with its guide enchants. When all are done it is the number of steps.
 */
private fun pathStep(guide: DianaGuide, scanned: List<ScannedSlot>, owned: Set<String>?): Int {
    val steps = guide.path.steps
    val enchanted = scanned.all { s ->
        s.state == SlotState.HAVE && s.slot.enchants.all { (s.enchants?.get(it.id) ?: 0) >= (it.level ?: 1) }
    }
    val open = steps.indexOfFirst { step ->
        val lines = step.details.filter { it.checked }.all { detailDone(guide, it, scanned, owned) }
        !lines || (step === steps.last() && !enchanted)
    }
    return if (open < 0) steps.size else open
}
