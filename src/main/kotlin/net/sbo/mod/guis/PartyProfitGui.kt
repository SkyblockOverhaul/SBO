package net.sbo.mod.guis

import java.util.Locale
import net.sbo.mod.SBO.mc
import net.sbo.mod.diana.DianaLootTables.Spade
import net.sbo.mod.diana.DianaRates
import net.sbo.mod.diana.PartyProfit
import net.sbo.mod.diana.PartySettings
import net.sbo.mod.diana.RareMob
import net.sbo.mod.diana.guide.menus.StatsMenuReader
import net.sbo.mod.guis.look.SboLook
import net.sbo.mod.guis.look.closeButton
import net.sbo.mod.guis.look.useSboScale
import net.sbo.mod.guis.look.useSboTheme
import net.sbo.mod.overlays.CrownOfAvarice
import net.sbo.mod.settings.categories.Trackers
import net.sbo.mod.utils.SboTimerManager
import net.sbo.mod.utils.data.DataManager.dianaTrackerMayorData
import net.sbo.mod.utils.game.ItemPrices
import net.sbo.weaveui.core.dom.component
import net.sbo.weaveui.core.dsl.ComponentScope
import net.sbo.weaveui.core.dsl.NodeBuilder
import net.sbo.weaveui.core.dsl.button
import net.sbo.weaveui.core.dsl.div
import net.sbo.weaveui.core.dsl.input
import net.sbo.weaveui.core.dsl.scroll
import net.sbo.weaveui.core.dsl.useEscapeBack
import net.sbo.weaveui.fabric.WeaveUI

internal object PartyProfitGui {
    private val styles = listOf("sbo:ui/confirm/confirm.css", "sbo:ui/partyprofit.css", SboLook.STYLE)

    private enum class Field(val label: String, val fallback: String, val max: Double, val min: Double = 0.0) {
        BPH("Solo BPH", "700", 5000.0, 1.0),
        TRACK("Tracking", "49.5", 1000.0),
        MF("Magic Find", "250", 500.0),
        OTHER("Team solo BPH", "", 5000.0, 1.0),
        OTHER_TRACK("Team Tracking", "", 1000.0),
        SOLO("Solo kill (s)", "2", 120.0),
        PARTY("Party kill (s)", "10", 120.0),
        VISIT("Time per visit (s)", "10", 120.0),
        ATTEND("Attendance %", "100", 100.0),
        SUCCESS("LS success %", "100", 100.0),
        COINS("Coins / own mob", "0", 1000000.0),
    }

    private data class Form(val fields: Map<Field, String>, val options: PartySettings) {
        fun value(field: Field): Double? {
            val raw = fields.getValue(field).trim()
            if (raw.isEmpty()) {
                if (field == Field.OTHER) return value(Field.BPH)
                if (field == Field.OTHER_TRACK) return value(Field.TRACK)
            }
            return raw.toDoubleOrNull()?.takeIf { it in field.min..field.max }
        }

        fun settings(): PartySettings {
            fun number(field: Field) = requireNotNull(value(field))
            return options.copy(
                bph = number(Field.BPH), tracking = number(Field.TRACK), mf = number(Field.MF),
                partnerBph = number(Field.OTHER), partnerTracking = number(Field.OTHER_TRACK),
                soloKill = number(Field.SOLO), partyKill = number(Field.PARTY), interruption = number(Field.VISIT),
                attendance = number(Field.ATTEND) / 100, success = number(Field.SUCCESS) / 100,
                extraCoinsPerMob = number(Field.COINS),
            )
        }
    }

    fun open() {
        val bph = DianaRates.getBurrowsPerHr(dianaTrackerMayorData, SboTimerManager.timerMayor)
        val tracking = StatsMenuReader.tracking.total
        val mf = StatsMenuReader.magicFind.total
        val initial = PartySettings(
            bph = bph.takeIf { it > 0 } ?: 700.0, tracking = tracking ?: 49.5,
            mf = mf?.coerceIn(0.0, 500.0) ?: 250.0,
            fish = Trackers.fourEyedFish, crown = CrownOfAvarice.consumesCoins(),
        )
        val sources = listOf(
            if (bph > 0) "Mayor BPH (may include parties)" else "example BPH",
            if (tracking != null) "saved Tracking" else "example Tracking",
            if (mf != null) "saved MF" else "example MF",
        ).joinToString()
        WeaveUI.open(component("PartyProfit") {
            useSboScale()
            useSboTheme("partyprofit")
            useEscapeBack { mc.gui.setScreen(null) }
            calculator(initial, sources) { settings ->
                PartyProfit(settings, CrownOfAvarice.levelingValue(1.0)) { ItemPrices.getItemPrice(it) }
            }
        }, styles, "Diana party profit")
    }

    internal fun ComponentScope.calculator(defaults: PartySettings, sources: String, calculate: (PartySettings) -> PartyProfit) {
        val initial = useMemo(defaults) {
            val fields = Field.entries.associateWith { it.fallback }.toMutableMap()
            fields[Field.BPH] = defaults.bph.toString()
            fields[Field.TRACK] = defaults.tracking.toString()
            fields[Field.MF] = defaults.mf.toString()
            Form(fields, defaults)
        }
        var form by useState(initial)
        var size by useState(6)
        var refresh by useState(0)
        val invalid = Field.entries.firstOrNull { form.value(it) == null }
        val model = useMemo(form, refresh) {
            if (invalid != null) null else calculate(form.settings())
        }
        div(className = "pp-window") {
            div(className = "pp-bar") {
                div(className = "pp-title") { +"Diana  /  Party profit" }
                button(onClick = { refresh++ }) { +"Refresh prices" }
                button(onClick = { form = initial }) { +"Reset" }
                closeButton { mc.gui.setScreen(null) }
            }
            scroll(className = "pp-scroll weaveui-autohide") {
                div(className = "pp-layout") {
                    div(className = "pp-controls") {
                        heading("Mythic Griffin  /  Inputs")
                        note("Loaded $sources. Check solo pace and effective stats. Blank team fields follow yours.")
                        for (field in Field.entries) {
                            div(className = "pp-line") {
                                div(className = if (field == invalid) "pp-bad" else "pp-label") { +field.label }
                                input(type = "text", value = form.fields.getValue(field), placeholder = "Same",
                                    className = "pp-input", onInput = { form = form.copy(fields = form.fields + (field to it.value)) })
                            }
                        }
                        val o = form.options
                        fun applyOptions(next: PartySettings) { form = form.copy(options = next) }
                        heading("Gear  /  ${o.chain} burrows")
                        div(className = "pp-wrap") {
                            button(onClick = { applyOptions(o.copy(spade = Spade.entries[(o.spade.ordinal + 1) % Spade.entries.size])) }) {
                                +o.spade.name.lowercase().replaceFirstChar { it.uppercase() }
                            }
                            toggle("Erudite", o.erudite) { applyOptions(o.copy(erudite = !o.erudite)) }
                            toggle("Fish", o.fish) { applyOptions(o.copy(fish = !o.fish)) }
                            toggle("Level Crown", o.crown) { applyOptions(o.copy(crown = !o.crown)) }
                            toggle("Shurikens", o.shurikens) { applyOptions(o.copy(shurikens = !o.shurikens)) }
                        }
                        note("Enter final MF including gear, before shurikens. Mob coins exclude Fish and treasure, before Crown.")
                    }
                    div(className = "pp-results") {
                        heading("Attend teammate calls")
                        div(className = "pp-wrap") {
                            for (mob in RareMob.entries) {
                                val on = mob in form.options.attend
                                toggle(mob.label, on) {
                                    val options = form.options
                                    val next = if (on) options.attend - mob else options.attend + mob
                                    form = form.copy(options = options.copy(attend = next))
                                }
                            }
                        }
                        note("Filters affect your visits only. Teammates attend all types. Misses still cost time and shurikens.")
                        if (invalid != null) {
                            div(className = "pp-bad") {
                                +"${invalid.label} needs a number from ${invalid.min.toInt()} to ${invalid.max.toInt()}."
                            }
                        } else if (model != null) {
                            comparison(model, size) { size = it }
                        }
                    }
                }
            }
        }
    }

    private fun NodeBuilder.toggle(label: String, on: Boolean, change: () -> Unit) {
        button(className = if (on) "pp-on" else "pp-off", onClick = { change() }) {
            +(if (on) "+ $label" else "- $label")
        }
    }

    private fun NodeBuilder.heading(text: String) = div(className = "pp-heading") { +text }
    private fun NodeBuilder.note(text: String) = div(className = "pp-note") { +text }
    private fun Double.f(digits: Int = 1) = "%,.${digits}f".format(Locale.ROOT, this)
    private fun Double.money() = "${(this / 1e6).f(2)}M"
    private fun NodeBuilder.cells(vararg values: String) {
        for (value in values) div(className = "pp-cell") { +value }
    }

    private fun NodeBuilder.comparison(model: PartyProfit, selected: Int, select: (Int) -> Unit) {
        val rows = (1..6).map { model.result(it) }
        val complete = model.unavailable.isEmpty()
        val best = if (complete) rows.filterNotNull().maxByOrNull { it.total } else null
        if (!complete) div(className = "pp-bad") {
            +"Partial totals. Missing ${model.unavailable.joinToString { it.replace('_', ' ') }}."
        }
        heading(if (best == null) "Hourly estimates" else "Best estimate  /  ${if (best.size == 1) "Solo" else "${best.size} players"}   ${best.total.money()}/h")
        div(className = "pp-row pp-note") { cells("Size", "BPH", "Own", "LS", "Net/h", "vs solo") }
        rows.forEachIndexed { index, row ->
            val size = index + 1
            val active = if (size == selected) " pp-selected" else ""
            button(className = "pp-row$active", onClick = { select(size) }) {
                if (row == null) +"$size players   /   Timing exceeds available hour"
                else cells(if (size == 1) "Solo" else "$size", row.bph.f(0), row.ownCount.f(), row.shares.f(),
                    row.total.money(), if (size == 1) "-" else row.delta.money())
            }
        }
        note("Select a row for details. Tracker prices before taxes. LS uses 20% rolls. Standard dye rates.")
        val row = rows[selected - 1] ?: return
        val s = model.settings
        heading(if (selected == 1) "Solo  /  Per hour" else "$selected players  /  Per hour")
        note("Own rares ${row.ownProfit.money()}   •   Lootshare ${row.shareProfit.money()}")
        note("Common mobs ${row.commonProfit.money()}   •   Treasure items ${row.treasureProfit.money()}")
        val source = if (s.crown) "Crown leveling" else "Coins"
        note("$source ${row.coinProfit.money()}   •   Shuriken cost ${row.expenses.money()}")
        if (row.progress > 0) note("Crown ${row.progress.money()} progress/h   •   ${(CrownOfAvarice.MAX_COINS / row.progress).f()} h from clean")
        if (selected > 1) {
            note("Each teammate ${row.pace.teammateBph.f(0)} BPH   •   ${(s.bph - row.bph).f()} burrows lost")
            note("${row.visits.f()} visits   •   ${(row.visits * s.interruption / 60).f()} minutes away")
            if (complete) {
                val minimum = model.minimumBph(selected)?.f() ?: "none"
                val maximum = model.maximumSeconds(selected)?.let { if (it == 120.0) "120+" else it.f() } ?: "none"
                note("Match solo   •   Min team solo BPH $minimum   •   Max visit (s) $maximum")
            }
        }
        heading("Rare spawns and expected drops")
        for (mob in RareMob.entries) {
            div(className = "pp-label") {
                +"${mob.label}   ${row.spawned(mob).f(2)} own   /   ${row.calls(mob).f(2)} calls   /   ${row.shared(mob).f(2)} LS"
            }
            note(row.expected(mob).entries.filter { it.key !in sharedItems }.joinToString("   •   ") {
                "${it.key.lowercase().replace('_', ' ')} ${it.value.f(3)}"
            })
        }
        note("Includes claws, gold and dye. Excludes shards, overlapping calls and unlisted expenses. Shurikens apply to every rare you attend or spawn.")
    }

    private val sharedItems = setOf("ANCIENT_CLAW", "ENCHANTED_GOLD", "ENCHANTED_ANCIENT_CLAW", "MYTHOLOGICAL_DYE")
}
