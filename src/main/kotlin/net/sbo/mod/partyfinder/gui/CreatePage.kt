package net.sbo.mod.partyfinder.gui

import net.sbo.mod.partyfinder.api.RequirementType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import net.sbo.weaveui.core.dom.component
import net.sbo.weaveui.core.dsl.NodeBuilder
import net.sbo.weaveui.core.dsl.button
import net.sbo.weaveui.core.dsl.checkbox
import net.sbo.weaveui.core.dsl.chips
import net.sbo.weaveui.core.dsl.classNames
import net.sbo.weaveui.core.dsl.div
import net.sbo.weaveui.core.dsl.h3
import net.sbo.weaveui.core.dsl.img
import net.sbo.weaveui.core.dsl.multiSelect
import net.sbo.weaveui.core.dsl.numberInput
import net.sbo.weaveui.core.dsl.p
import net.sbo.weaveui.core.dsl.scroll
import net.sbo.weaveui.core.dsl.segmented
import net.sbo.weaveui.core.dsl.select
import net.sbo.weaveui.core.dsl.span
import net.sbo.weaveui.core.dsl.textarea
import net.sbo.weaveui.core.dsl.tooltip
import net.sbo.weaveui.core.dsl.useToast
import net.sbo.mod.partyfinder.PartyCategories
import net.sbo.mod.partyfinder.PartyFinderManager
import net.sbo.mod.partyfinder.PartyTarget
import net.sbo.mod.partyfinder.ProblemText
import net.sbo.mod.partyfinder.ReqMatcher
import net.sbo.mod.partyfinder.api.ItemChoice
import net.sbo.mod.partyfinder.OwnStats
import net.sbo.mod.partyfinder.api.MemberView
import net.sbo.mod.partyfinder.api.ReqDef
import net.sbo.mod.utils.data.DataManager
import net.sbo.mod.utils.data.save
import net.sbo.mod.utils.data.configs.partyfinder.PartyDraft

internal data class CreateProps(val target: PartyTarget, val own: MemberView?, val inQueue: Boolean, val onRules: () -> Unit = {})

/** Input from outside the window. It goes into every subcategory of partyType the player opens, but only once, so later edits stay. */
internal class CreatePrefill(private val partyType: String, private val edit: PartyDraft.() -> Unit) {
    private val used = mutableSetOf<String>()

    fun applyTo(target: PartyTarget, draft: PartyDraft) {
        if (target.partyType == partyType && used.add(target.key)) draft.edit()
    }
}

private val json = Json { ignoreUnknownKeys = true }

/** Starts with the last input for this party type. */
internal val CreatePage = component<CreateProps>("CreatePage") { props ->
    val target = props.target
    val config = DataManager.partyFinderConfigState
    var draft by useStateLazy { startDraft(target).edited { wantedRoles = target.fittingRoles(ownRole, wantedRoles).toMutableList() } }
    val latest = useRef(draft)
    latest.current = draft
    val toast = useToast()

    // Keeps the input when switching pages or closing the window
    useEffect {
        onCleanup {
            config.drafts[target.key] = latest.current
            config.save()
        }
    }

    fun change(block: PartyDraft.() -> Unit) {
        draft = draft.edited(block)
    }

    // A slayer tier (or another field stats depend on) other than the default needs own stats for it
    val statOptions = OwnStats.statOptions(target, draft.options)
    val defaultOptions = statOptions == OwnStats.statOptions(target)
    var ownForOptions by useState<MemberView?>(null)
    val wantedOptions = useRef(statOptions)
    useEffect(target.key, statOptions) {
        wantedOptions.current = statOptions
        if (defaultOptions) return@useEffect
        ownForOptions = OwnStats.cached(target, statOptions)
        OwnStats.get(target, statOptions, onError = {}) { me -> if (wantedOptions.current == statOptions) ownForOptions = me }
    }
    val own = if (defaultOptions) props.own else ownForOptions

    // Filled when the server refused the party because players miss requirements
    var problems by useState(PartyFinderManager.createProblems)
    useInterval(500) { problems = PartyFinderManager.createProblems }

    fun submit() {
        val final = draft.edited {}
        config.drafts[target.key] = final
        config.save()
        PartyFinderManager.createParty(final)
        toast.info(if (PartyFinderManager.inQueue) "Updating your party, this can takes a few seconds..." else "Creating your party, this takes a few seconds...")
    }

    scroll(className = "pf-form weaveui-autohide") {
        val opensAt = target.opensAt
        if (!target.open && target.createOpen && opensAt != null) {
            div(className = "pf-banner") { +"This event starts in ${until(opensAt)}. You can already list your party." }
        } else if (!target.open) {
            div(className = "pf-banner") {
                img(src = "${StatView.ICONS}/lock.svg", className = "pf-icon")
                val listable = target.createOpensAt
                if (listable == null) {
                    +" ${target.label} parties can only be created while the event is running."
                } else {
                    +" ${target.label} parties can be listed from one hour before the event starts, that is in ${until(listable)}."
                }
            }
        }
        target.info?.let { div(className = "pf-hint") { +it } }

        h3(className = "pf-section") { +"Party size" }
        div(className = "pf-size-row") {
            numberInput(value = draft.partySize, onChange = { size -> change { partySize = size } }, min = target.minSize, max = target.maxSize)
            span(className = "pf-muted") { +if (draft.partySize == target.maxSize) "full party" else sizeLabel(draft.partySize) }
        }
        p(className = "pf-hint") { +"${target.label} parties can have up to ${target.maxSize} players." }

        h3(className = "pf-section") { +"Requirements" }
        p(className = "pf-hint") { +"Players who don't meet these can't join. Leave a field empty or at \"Any\" for no requirement. Your own value is shown on the right." }
        div(className = "pf-fields") {
            target.reqs.forEach { def -> reqField(def, draft, own, ::change) }
        }

        val shownOptions = target.options
        if (shownOptions.isNotEmpty()) {
            h3(className = "pf-section") { +"Party settings" }
            div(className = "pf-fields") {
                shownOptions.forEach { partyOption ->
                    div(className = "pf-field", key = partyOption.id) {
                        optionLabel(partyOption, className = "pf-field-label")
                        div(className = "pf-field-input") {
                            if (partyOption.multiple) {
                                multiSelect(
                                    values = partyOption.picks(draft.options[partyOption.id] ?: partyOption.default),
                                    onChange = { ids -> change { options[partyOption.id] = partyOption.picks(ids.joinToString(",")).joinToString(",") } },
                                    placeholder = "Any"
                                ) {
                                    partyOption.values.forEach { option(it.id, it.label) }
                                }
                            } else if (partyOption.values.size > 3) {
                                // Too many values side by side, e.g. the hotspot locations
                                select(value = draft.options[partyOption.id] ?: partyOption.default, onChange = { e -> change { options[partyOption.id] = e.value } }) {
                                    partyOption.values.forEach { option(it.id, it.label) }
                                }
                            } else {
                                // Narrow windows cut the segments off, the CSS shows the dropdown there instead
                                val value = draft.options[partyOption.id] ?: partyOption.default
                                div(className = "pf-wide-only") {
                                    segmented(value = value, onChange = { picked -> change { options[partyOption.id] = picked } }) {
                                        partyOption.values.forEach { option(it.id, it.label) }
                                    }
                                }
                                div(className = "pf-narrow-only") {
                                    select(value = value, onChange = { e -> change { options[partyOption.id] = e.value } }) {
                                        partyOption.values.forEach { option(it.id, it.label) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (target.roles.isNotEmpty()) {
            h3(className = "pf-section") { +"Wanted roles" }
            p(className = "pf-hint") { +"Optional. If you pick roles, everyone who wants to join has to choose one of them." }
            ROLE_HINTS[target.key]?.let { hint -> p(className = "pf-hint") { +hint } }
            val limit = target.roleLimit ?: Int.MAX_VALUE
            div(className = "pf-fields") {
                div(className = "pf-field", key = "ownRole") {
                    span(className = "pf-field-label") { +"Your role" }
                    div(className = "pf-field-input") {
                        select(value = draft.ownRole.orEmpty(), onChange = { e ->
                            change {
                                ownRole = e.value.ifEmpty { null }
                                // The own place counts towards the role limit, so one place for others may have to go
                                ownRole?.let { if (wantedRoles.count { r -> r == it } + 1 > limit) wantedRoles.remove(it) }
                                wantedRoles = target.fittingRoles(ownRole, wantedRoles).toMutableList()
                            }
                        }) {
                            option("", "No role")
                            target.roles.forEach { option(it.id, it.label) }
                        }
                    }
                }
            }
            p(className = "pf-hint") { +"Optional. Pick the roles you are looking for. Your own role is included." }
            if (target.roleLimit == 1) {
                val own = draft.ownRole
                chips(values = draft.wantedRoles + listOfNotNull(own), onChange = { roles -> change { wantedRoles = roles.filter { it != own }.toMutableList() } }) {
                    target.roles.forEach {
                        val mine = it.id == own
                        option(it.id, if (mine) "${it.label} (you)" else it.label, disabled = mine, title = if (mine) "You play this one yourself." else null)
                    }
                }
            } else {
                p(className = "pf-hint") { +"Click a role to add a player for it, right click to remove one." }
                roleCountChips(target, draft, ::change)
            }
        }

        h3(className = "pf-section") { +"Note" }
        p(className = "pf-hint") { +"Write here what the fields above don't cover, like the sea creature you hunt or how many runs you plan." }
        // Drafts saved before the two line limit may have more lines
        val note = PartyFinderManager.limitNoteLines(draft.note)
        textarea(
            value = note,
            onChange = { e -> change { this.note = e.value } },
            placeholder = "Write a short note for your party",
            rows = PartyFinderManager.NOTE_MAX_LINES,
            maxLength = PartyFinderManager.NOTE_MAX_LENGTH,
            maxLines = PartyFinderManager.NOTE_MAX_LINES,
            className = "pf-note-input"
        )
        p(className = "pf-hint") {
            +"${note.length}/${PartyFinderManager.NOTE_MAX_LENGTH}. Letters, numbers, spaces and , . ! ? - _ + / : ' ( ) only, other characters are removed."
        }

        val missed = problems?.takeIf { it.first == target.key }?.second.orEmpty()
        if (missed.isNotEmpty()) {
            div(className = "pf-problems") {
                p(className = "pf-problems-title") { +"Not everyone in your party meets the requirements:" }
                missed.groupBy { it.name }.forEach { (name, own) ->
                    div(className = "pf-problem-player", key = name) {
                        p(className = "pf-problem-name") { +name }
                        own.forEach { p(className = "pf-problem") { +ProblemText.describe(it, target) } }
                    }
                }
                p(className = "pf-hint") { +ProblemText.MEMBERS_RELOAD_HINT }
            }
        }

        div(className = "pf-form-buttons") {
            button(onClick = { draft = PartyDraft(target.partyType, target.subType, target.maxSize) }) { +"Reset" }
            val createHint =
                if (props.inQueue) "Updates your queued party with the new requirements and settings. Everyone in your party has to meet them too."
                else "You must be alone or the party leader. Everyone in your party has to meet the requirements too."
            tooltip(createHint, placement = "top", className = "pf-tip") {
                button(className = "primary", disabled = !target.createOpen, onClick = { submit() }) {
                    +if (props.inQueue) "Update party" else "Create party"
                }
            }
        }
        p(className = "pf-hint pf-rules-hint") {
            +"By listing a party you agree to the "
            span(className = "pf-link", onClick = { props.onRules() }) { +"rules" }
            +"."
        }
    }
}

private fun startDraft(target: PartyTarget): PartyDraft {
    val queued = PartyFinderManager.draft?.takeIf { PartyFinderManager.inQueue && it.key == target.key }
    val saved = queued ?: DataManager.partyFinderConfigState.drafts[target.key]
    val draft = saved?.edited {} ?: PartyDraft(target.partyType, target.subType, target.maxSize)
    return draft.edited {
        partyType = target.partyType
        subType = target.subType
        partySize = target.clampSize(partySize)
        // Saved drafts may name a role the target no longer has
        if (target.roles.none { it.id == ownRole }) ownRole = null
        PartyFinderGui.prefill?.applyTo(target, this)
    }
}

/** A copy with its own maps, so state changes never touch the saved config. */
private fun PartyDraft.edited(block: PartyDraft.() -> Unit): PartyDraft = deepCopy().apply(block)

private fun NodeBuilder.reqField(def: ReqDef, draft: PartyDraft, own: MemberView?, change: (PartyDraft.() -> Unit) -> Unit) {
    val stat = def.stat
    val saved = draft.reqs[stat]?.let { runCatching { json.parseToJsonElement(it) }.getOrNull() }
    fun save(value: String?) = change { if (value == null) { reqs.remove(stat) } else { reqs[stat] = value } }

    div(className = classNames("pf-field", "wide" to (def.requirementType == RequirementType.ANY_OF)), key = stat) {
        statLabel(stat, own, className = "pf-field-label")
        div(className = "pf-field-input") {
            when (def.requirementType) {
                RequirementType.MIN -> {
                    val number = (saved as? JsonPrimitive)?.doubleOrNull
                    val labels = PartyCategories.stat(stat)?.valueLabels.orEmpty()
                    val max = PartyCategories.stat(stat)?.max ?: Int.MAX_VALUE
                    if (labels.isNotEmpty()) {
                        select(value = (number?.toInt() ?: 0).toString(), onChange = { e -> save(e.value.takeIf { it != "0" }) }) {
                            option("0", "Any")
                            labels.forEachIndexed { i, label ->
                                if (i > 0) option(i.toString(), ProblemText.orBetter(label, i == labels.lastIndex), className = StatView.numberColor(stat, i.toDouble()))
                            }
                        }
                    } else {
                        numberInput(
                            value = number?.coerceAtMost(max.toDouble()),
                            onChange = { v -> save(v?.takeIf { it > 0 }?.let(StatView::reqNumber)) },
                            allowEmpty = true,
                            min = 1.0,
                            max = max.toDouble(),
                            decimals = 1,
                            className = number?.let { StatView.numberColor(stat, it) }
                        )
                    }
                }
                RequirementType.FLAG -> checkbox(
                    checked = saved?.isTrue() == true,
                    onChange = { e -> save(if (e.checked) "true" else null) },
                    label = "Required"
                )
                RequirementType.RARITY -> {
                    // The lowest rarity asks for nothing, e.g. everyone playing Diana has at least a Common Griffin
                    val lowest = ReqMatcher.RARITIES.first()
                    val rarity = (saved as? JsonPrimitive)?.contentOrNull?.takeUnless { it.equals(lowest, ignoreCase = true) }.orEmpty()
                    select(value = rarity, onChange = { e -> save(e.value.takeIf { it.isNotEmpty() }?.let { "\"$it\"" }) }) {
                        option("", "Any")
                        ReqMatcher.RARITIES.drop(1).forEach { rarity ->
                            option(rarity, ProblemText.rarityNeed(rarity), className = StatView.rarityColor(rarity))
                        }
                    }
                }
                RequirementType.ANY_OF -> anyOfInput(def, saved, ::save)
                null -> Unit
            }
        }
        if (own != null) {
            val meets = saved?.let { StatView.meets(def, it, own) }
            val text = "You: ${StatView.value(stat, own.stats[stat], own = true, playtimeLeftMs = own.reported[stat]?.playtimeLeftMs)}"
            // Always met or not met colors, never Hypixel colors
            span(className = classNames("pf-own", "ok" to (meets == true), "bad" to (meets == false)), title = text) {
                if (meets == false) span(className = "pf-mark") { +"× " }
                +text
            }
        }
    }
}

/** Pick several items, players need one or all of them; Kuudra armor gets the lowest tier, pets the lowest rarity. */
private fun NodeBuilder.anyOfInput(def: ReqDef, saved: JsonElement?, save: (String?) -> Unit) {
    val all = ReqMatcher.matchesAll(saved)
    val picks = ReqMatcher.picks(saved).mapNotNull { pick ->
        when (pick) {
            is JsonObject -> (pick["id"] as? JsonPrimitive)?.contentOrNull?.let {
                it to ((pick["minTier"] ?: pick["minRarity"]) as? JsonPrimitive)?.contentOrNull
            }
            is JsonPrimitive -> pick.contentOrNull?.let { it to null }
            else -> null
        }
    }
    fun store(next: List<Pair<String, String?>>, matchAll: Boolean = all) {
        if (next.isEmpty()) return save(null)
        val list = buildJsonArray {
            next.forEach { (id, minimum) ->
                val field = def.choices.firstOrNull { it.id == id }?.minimumField
                if (minimum == null || field == null) add(JsonPrimitive(id)) else add(buildJsonObject { put("id", id); put(field, minimum) })
            }
        }
        save((if (matchAll) buildJsonObject { put("match", "all"); put("picks", list) } else list).toString())
    }

    div(className = "pf-any-of") {
        multiSelect(
            values = picks.map { it.first },
            onChange = { ids -> store(ids.map { id -> id to picks.firstOrNull { it.first == id }?.second }) },
            placeholder = "Any",
            searchable = def.choices.size > 8,
            searchPlaceholder = "Search..."
        ) {
            // Pets take the color of the lowest rarity the party asks for
            def.choices.forEach { choice ->
                val petRarity = picks.firstOrNull { it.first == choice.id }?.second?.takeIf { choice.rarities.isNotEmpty() } ?: choice.rarities.firstOrNull()
                option(choice.id, choice.label, className = choice.rarity?.let(StatView::itemRarityClass) ?: petRarity?.let(StatView::rarityColor))
            }
        }
        if (picks.size > 1) {
            div(className = "pf-match") {
                span(className = "pf-match-label") { +"Match" }
                segmented(value = if (all) "all" else "any", onChange = { mode -> store(picks, mode == "all") }) {
                    option("any", "Any")
                    option("all", "All")
                }
            }
        }
        picks.forEach { (id, minimum) ->
            val choice: ItemChoice = def.choices.firstOrNull { it.id == id } ?: return@forEach
            if (choice.minimumField == null) return@forEach
            div(className = "pf-tier-row", key = id) {
                span { +"${choice.label}, at least " }
                val lowest = if (choice.tiers) ReqMatcher.KUUDRA_TIERS.first() else choice.rarities.first()
                select(value = minimum?.takeUnless { it.equals(lowest, ignoreCase = true) }.orEmpty(), onChange = { e ->
                    store(picks.map { if (it.first == id) id to e.value.takeIf { v -> v.isNotEmpty() } else it })
                }) {
                    // The lowest tier or rarity asks for nothing extra, so it stands for no minimum
                    if (choice.tiers) {
                        ReqMatcher.KUUDRA_TIERS.forEachIndexed { i, tier -> option(if (i == 0) "" else tier, ProblemText.title(tier)) }
                    } else {
                        choice.rarities.forEachIndexed { i, rarity ->
                            option(if (i == 0) "" else rarity, ProblemText.title(rarity), className = StatView.rarityColor(rarity))
                        }
                    }
                }
            }
        }
    }
}

/**
 * Role buttons with a count. A click adds a player for the role and a right click removes one. Once the role
 * is full, a click resets it. The count includes the leader's own role, so the buttons show the whole party.
 */
private fun NodeBuilder.roleCountChips(target: PartyTarget, draft: PartyDraft, change: (PartyDraft.() -> Unit) -> Unit) {
    val places = draft.partySize - 1
    fun setCount(roleId: String, count: Int) = change {
        val wanted = wantedRoles.filter { it != roleId } + List(count) { roleId }
        // Definition order, so every list shows the roles the same way
        wantedRoles = target.roles.asSequence().flatMap { r -> wanted.filter { it == r.id } }.toMutableList()
    }
    div(className = "weaveui-chips") {
        target.roles.forEach { role ->
            val mine = if (role.id == draft.ownRole) 1 else 0
            val count = draft.wantedRoles.count { it == role.id }
            val free = places - draft.wantedRoles.size
            val limit = (target.roleLimit ?: Int.MAX_VALUE) - mine
            val fits = target.roleWeightLimit?.let { most ->
                draft.wantedRoles.sumOf { target.roleWeight(it) } + target.roleWeight(draft.ownRole) + role.weight <= most
            } != false
            div(
                className = classNames("weaveui-chip", "selected" to (count + mine > 0)),
                key = "role:${role.id}",
                onClick = { setCount(role.id, if (free > 0 && count < limit && fits) count + 1 else 0) },
                onContextMenu = { if (count > 0) setCount(role.id, count - 1) }
            ) {
                if (count + mine > 0) span(className = "pf-role-count") { +"${count + mine}×" }
                span { +role.label }
            }
        }
    }
}

// Extra help for roles that need to fit together
private val ROLE_HINTS = mapOf(
    "bestiary/dragons" to "A party can place up to 8 eyes. The player who places 2 Eyes needs to deal the most damage to get the best loot. Leechers place no eyes and need to be careful not to deal too much damage."
)
