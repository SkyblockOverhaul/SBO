package net.sbo.mod.customizer.render

import com.google.common.collect.MapMaker
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap
import java.util.WeakHashMap
import net.minecraft.ChatFormatting
import net.minecraft.client.gui.components.ComponentRenderUtils
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.Style
import net.minecraft.util.FormattedCharSequence
import net.minecraft.util.FormattedCharSink
import net.sbo.mod.SBO.mc
import net.sbo.mod.customizer.SboCustomizer
import net.sbo.mod.customizer.SboCustomizer.LOGO
import net.sbo.mod.customizer.SboCustomizer.NAMES_ALL
import net.sbo.mod.customizer.SboCustomizer.NAMES_OFF
import net.sbo.mod.customizer.SboCustomizer.NAMES_OWN
import net.sbo.mod.customizer.SboCustomizer.animates
import net.sbo.mod.customizer.SboCustomizer.blacklist
import net.sbo.mod.customizer.SboCustomizer.byName
import net.sbo.mod.customizer.SboCustomizer.chatTags
import net.sbo.mod.customizer.SboCustomizer.logo
import net.sbo.mod.customizer.SboCustomizer.movingEverywhere
import net.sbo.mod.customizer.SboCustomizer.own
import net.sbo.mod.customizer.SboCustomizer.ownUuid
import net.sbo.mod.customizer.SboCustomizer.safe
import net.sbo.mod.customizer.SboCustomizer.showInChat
import net.sbo.mod.customizer.SboCustomizer.shown
import net.sbo.mod.customizer.SboCustomizer.team
import net.sbo.mod.customizer.SboCustomizer.uuidOf
import net.sbo.mod.customizer.data.CustomizerBlacklist
import net.sbo.mod.customizer.data.CustomizerPart
import net.sbo.mod.customizer.data.PlayerCustomizer
import net.sbo.mod.customizer.data.TeamTagPlace
import net.sbo.mod.customizer.render.CustomizerEffects.animationTimeMillis
import net.sbo.mod.customizer.render.CustomizerEffects.changesAt
import net.sbo.mod.customizer.render.CustomizerRecolor.colorsMove
import net.sbo.mod.customizer.render.CustomizerRecolor.isNameChar
import net.sbo.mod.customizer.render.CustomizerRecolor.recolor
import net.sbo.mod.utils.chat.ChatUtils.forEachStyledPart
import net.sbo.mod.utils.data.DataManager

/** Customizers in chat (sender and names inside messages, moving ones built again every frame) and in any other drawn text. */
internal object CustomizerChat {
    /** The sender stands before the first ": " of a chat line: "[296] [MVP+] Name: hi", "Party > Name: hi", "From Name: hi". */
    private const val MAX_SENDER_LENGTH = 80
    private const val NPC_TAG = "[NPC] "
    // Only Guild chat can put a bracketed rank between the sender and the colon.
    private const val SENDER_NAME = """(?<![A-Za-z0-9_])([A-Za-z0-9_]{1,16})"""
    private val SENDER = Regex("""$SENDER_NAME\s*$""")
    private val GUILD_SENDER = Regex("""$SENDER_NAME(?:\s+\[[^\[\]]+])?\s*$""")
    /** A whole word, so the end of a longer word never reads as a name. */
    private val MENTION = Regex("[A-Za-z0-9_]+")

    fun clearCache() {
        nameIndex = null
        synchronized(scans) { scans.clear() }
    }

    /**
     * The sender of a chat line: team tag in front, customizer color and the SBO logo behind the name.
     * With [NAMES_OWN] or [NAMES_ALL] names inside the message get tag and color too.
     * Lines with moving customizers are built again while they are drawn, see [animatedChatLine].
     */
    fun decorateChat(line: Component): Component = safe(line) {
        val decorated = decorateChatOf(line, animate = false)
        if (decorated !== line && movesInChat(line)) animatedMessages[decorated] = AnimatedMessage(line)
        decorated
    }

    /** Use the live chat rules without registering the preview as a message in chat history. */
    internal fun previewChat(line: Component): Component = safe(line) { decorateChatOf(line, animate = true) }

    internal fun previewMenu(line: Component, name: String): Component {
        val data = DataManager.sboData
        if (!data.customizerReplaceEverywhere || blacklist.hidesOutsideChat(name) || wantedNames()?.invoke(name) != true) return line
        val player = byName[name.lowercase()] ?: return line
        return SboCustomizer.previewMention(player, line, name, 0, animate = name.lowercase() in movingEverywhere, everywhere = true)
    }

    /** Whether a name the chat line decorates has moving colors or chars that the viewer lets move in chat. */
    private fun movesInChat(line: Component): Boolean {
        if (DataManager.sboData.customizerAnimationsInChat == NAMES_OFF) return false
        val plain = ChatFormatting.stripFormatting(line.string) ?: return false
        return MENTION.findAll(plain).any { animatesInChat(it.value) }
    }

    /**
     * Whose customizer moves in chat: nobody's, only your own or everyone's whose animations the viewer allows.
     * Chars move in chat too, so it checks like above heads: colors only while the viewer allows them, chars always
     * (Motion off already took them out).
     */
    private fun animatesInChat(name: String): Boolean {
        val lower = name.lowercase()
        val customizer = byName[lower] ?: return false
        val uuid = uuidOf(customizer.uuid) ?: return false
        val allowed = when (DataManager.sboData.customizerAnimationsInChat) {
            NAMES_ALL -> true
            NAMES_OWN -> uuid == ownUuid()
            else -> false
        }
        if (!allowed) return false
        val parts = listOf(CustomizerPart.NAME, CustomizerPart.LEVEL, CustomizerPart.RANK).filter { customizer.shows(it, TeamTagPlace.CHAT) } +
            listOfNotNull(CustomizerPart.TAG.takeIf { lower in chatTags })
        return parts.any { changesAt(customizer.colorOf(it), it, TeamTagPlace.HEAD, animates(uuid)) }
    }

    private class AnimatedMessage(val original: Component) {
        var frame = -1L
        var width = -1
        var lines: List<FormattedCharSequence> = emptyList()
    }
    private class AnimatedLine(val message: AnimatedMessage, val width: Int, val index: Int, val count: Int)
    /** By the objects themselves (weak, by identity), gone once the chat drops the message; [animatedLines] the same. */
    private val animatedMessages: MutableMap<Component, AnimatedMessage> = MapMaker().weakKeys().makeMap()
    private val animatedLines: MutableMap<FormattedCharSequence, AnimatedLine> = MapMaker().weakKeys().makeMap()
    // The font hook sees wrapped chat and non-chat text alike, including lines with no sender.
    private val chatLines: MutableMap<FormattedCharSequence, Boolean> = MapMaker().weakKeys().makeMap()
    private const val CHAT_FRAME_MS = 25L

    /** The chat split a message into lines; lines of a message with moving customizers are remembered. */
    fun splitChatLines(content: Component, width: Int, lines: List<FormattedCharSequence>) {
        for (line in lines) chatLines[line] = true
        if (animatedMessages.isEmpty()) return
        val message = animatedMessages[content] ?: return
        lines.forEachIndexed { i, line -> animatedLines[line] = AnimatedLine(message, width, i, lines.size) }
    }

    /**
     * A chat line with moving customizers as it looks right now, null for every other text. Built once per frame for all
     * lines of the message; colors and motion never change the width, so it splits the same.
     */
    fun animatedChatLine(text: FormattedCharSequence?): FormattedCharSequence? {
        if (text == null || animatedLines.isEmpty()) return null
        val line = animatedLines[text] ?: return null
        return safe(null) {
            val message = line.message
            val frame = animationTimeMillis() / CHAT_FRAME_MS
            synchronized(message) {
                if (message.frame != frame || message.width != line.width) {
                    val decorated = decorateChatOf(message.original, animate = true)
                    message.lines = ComponentRenderUtils.wrapComponents(decorated, line.width, mc.font)
                    message.frame = frame
                    message.width = line.width
                }
                message.lines.takeIf { it.size == line.count }?.get(line.index)
            }
        }
    }

    /** Names inside the message go right to left, so a tag put in never moves the names still to come; the sender stands before all of them. */
    private fun decorateChatOf(line: Component, animate: Boolean): Component {
        val mentions = DataManager.sboData.customizerNamesInChat
        if (mentions != NAMES_OWN && !showInChat && team.isEmpty() && own() == null || byName.isEmpty() && chatTags.isEmpty()) return line
        val plain = plainOf(line) ?: return line
        if (LOGO in plain) return line
        var out = line
        forEachChatName(plain, blacklist, wantedNames()) { name, start, mention ->
            if (mention || shownInChat(name)) out = decorateChatName(out, name, from = start, mention = mention, animate = animate)
        }
        return out
    }

    internal inline fun forEachChatName(
        plain: String, rules: CustomizerBlacklist, noinline wanted: ((String) -> Boolean)?,
        visit: (name: String, start: Int, mention: Boolean) -> Unit
    ) {
        val colon = plain.indexOf(": ").takeIf { it in 1..MAX_SENDER_LENGTH }
        if (wanted != null) {
            val mentions = MENTION.findAll(plain, colon?.plus(2) ?: 0)
                .filter { wanted(it.value) && !rules.hidesMention(it.value) }
            for (match in mentions.toList().asReversed()) visit(match.value, match.range.first, true)
        }
        val sender = colon?.let { end -> senderOf(plain.take(end)) } ?: return
        if (!rules.hidesSender(sender.value)) visit(sender.value, sender.range.first, false)
    }

    /**
     * The line as [recolor] reads it, so the places of names match. An object such as the head of Chat Heads is one
     * placeholder char here. Its string would be "[Name head]" and push every name behind it.
     */
    private fun plainOf(line: Component): String? {
        val out = StringBuilder()
        line.forEachStyledPart { _, text -> out.append(text) }
        return ChatFormatting.stripFormatting(out.toString())
    }

    internal fun senderOf(beforeColon: String): MatchGroup? {
        if (NPC_TAG in beforeColon) return null
        val pattern = if (beforeColon.startsWith("Guild > ")) GUILD_SENDER else SENDER
        return pattern.find(beforeColon)?.groups?.get(1)
    }

    /** Which names inside a message get their look, null while names in messages are off. */
    private fun wantedNames(): ((String) -> Boolean)? = when (DataManager.sboData.customizerNamesInChat) {
        NAMES_ALL -> ::shownInChat
        NAMES_OWN -> ownName()?.let { own -> { name: String -> name.equals(own, ignoreCase = true) } }
        else -> null
    }

    private fun shownInChat(name: String): Boolean {
        if (name.length > 16) return false
        val lowercaseName = name.lowercase()
        return (lowercaseName in byName || lowercaseName in chatTags) && shown(showInChat, name, lowercaseName)
    }

    /** Your own name while you have a customizer or a team tag in chat. */
    private fun ownName(): String? = own()?.name ?: team[ownUuid()]?.name?.takeIf { it.lowercase() in chatTags }

    /** Mentions can have a rank and team tag. Only senders get the logo. */
    private fun decorateChatName(line: Component, name: String, from: Int, mention: Boolean, animate: Boolean): Component {
        val customizer = byName[name.lowercase()]
        val moving = animate && animatesInChat(name)
        return recolor(
            line, name, customizer, TeamTagPlace.CHAT,
            tag = chatTags[name.lowercase()]?.takeIf { !mention || DataManager.sboData.customizerNamesTag },
            afterName = customizer?.takeIf { !mention && it.shows(CustomizerPart.LOGO, TeamTagPlace.CHAT) }?.let { Component.literal(" ").append(logo()) },
            from = from,
            mention = mention,
            animate = moving && colorsMove(name),
            moveChars = moving,
        )
    }

    /**
     * Recolors the customizer holders' names that names in messages picks (and the level/rank in front of them) in any text that is drawn:
     * GUIs, titles, signs, scoreboards, books... Returns null when nothing changes.
     */
    /** A name tag of a supporter whose look above the head is off, see [SboCustomizer.PLAIN_MARK]. */
    private fun isPlainNameTag(text: FormattedCharSequence): Boolean {
        var marked = false
        text.accept { _, style, _ ->
            marked = style.insertion == SboCustomizer.PLAIN_MARK
            !marked
        }
        return marked
    }

    fun replaceEverywhere(text: FormattedCharSequence?): FormattedCharSequence? {
        if (text == null || !DataManager.sboData.customizerReplaceEverywhere || byName.isEmpty()) return null
        return safe(null) { replaceEverywhereOf(text) }
    }

    /**
     * Names in messages decides whose names are recolored, off recolors none. Every drawn text passes here (drt and SkyOcean
     * scanning all of it cost players whole frames). Chat lines and most component text come back as the same object every
     * frame, so what was found in it is kept: text without a name then costs one lookup, text whose colors stand still is
     * built once. Names go right to left like inside chat messages, without tag or logo, so the text keeps its width and
     * recoloring it again changes nothing.
     */
    private fun replaceEverywhereOf(text: FormattedCharSequence): FormattedCharSequence? {
        val mode = DataManager.sboData.customizerNamesInChat
        if (mode == NAMES_OFF) return null
        val list = byName
        val inChat = showInChat
        val known = synchronized(scans) { scans[text] }?.takeIf { it.list === list && it.mode == mode && it.inChat == inChat }
        if (known != null) {
            if (known.found.isEmpty()) return null
            known.still?.let { return it }
        }
        val chat = text in chatLines
        val found = known?.found ?: run {
            val own = when (mode) {
                NAMES_ALL -> null
                NAMES_OWN -> ownName() ?: return null
                else -> return null
            }
            val index = nameIndex?.takeIf { it.source === list } ?: NameIndex(list).also { nameIndex = it }
            val matches = index.scan(text, own, inChat)
            if (matches.isEmpty()) return@run matches
            val plain = StringBuilder()
            text.accept { _, _, codePoint -> plain.appendCodePoint(codePoint); plain.length < MAX_SENDER_LENGTH + 2 }
            val start = nameScanStart(plain)
            val hidden = if (chat) blacklist::hidesMention else blacklist::hidesOutsideChat
            matches.filterNot { it.start < start || hidden(it.entry.player.name) }
        }
        if (found.isEmpty() || isPlainNameTag(text)) {
            synchronized(scans) { scans[text] = Scan(list, mode, inChat, emptyList(), null) }
            return null
        }

        val runs = ArrayList<Pair<String, Style>>()
        val run = StringBuilder()
        var runStyle: Style? = null
        text.accept { _, style, codePoint ->
            if (style != runStyle) {
                runStyle?.let { runs += run.toString() to it }
                run.setLength(0)
                runStyle = style
            }
            run.appendCodePoint(codePoint)
            true
        }
        runStyle?.let { runs += run.toString() to it }

        var out: Component = Component.empty().also { line -> runs.forEach { (s, style) -> line.append(Component.literal(s).withStyle(style)) } }
        var still = true
        for (i in found.indices.reversed()) {
            val name = found[i]
            val animate = name.entry.key in movingEverywhere
            if (animate) still = false
            out = recolor(
                out, name.entry.player.name, name.entry.player, TeamTagPlace.CHAT,
                animate = animate, from = name.start, mention = chat, forceRank = !chat, keepWidth = true,
            )
        }
        val result = out.visualOrderText
        synchronized(scans) { scans[text] = Scan(list, mode, inChat, found, result.takeIf { still }) }
        return result
    }

    // Replace Everywhere also sees chat lines. Skip the NPC label and speaker, keeping mentions in the dialogue.
    internal fun nameScanStart(plain: CharSequence): Int {
        val tag = plain.indexOf(NPC_TAG)
        if (tag < 0) return 0
        val colon = plain.indexOf(": ")
        return if (colon in tag + NPC_TAG.length..MAX_SENDER_LENGTH) colon + 2 else 0
    }

    @Volatile private var nameIndex: NameIndex? = null

    // Index only the winners of byName's case-insensitive deduplication.
    internal class NameIndex(val source: Map<String, PlayerCustomizer>) {
        private val buckets = Int2ObjectOpenHashMap<List<Entry>>()

        init {
            for ((key, player) in source) {
                val hash = player.name.hashCode()
                buckets[hash] = buckets[hash].orEmpty() + Entry(key, player)
            }
        }

        fun scan(text: FormattedCharSequence, own: String?, inChat: Boolean): List<FoundName> {
            val scanner = Scanner(own, inChat)
            text.accept(scanner)
            return scanner.finish()
        }

        private inner class Scanner(val own: String?, val inChat: Boolean) : FormattedCharSink {
            private val word = CharArray(16)
            private var length = 0
            private var hash = 0
            private var offset = 0
            private var logo = false
            private var found: MutableList<FoundName>? = null

            override fun accept(index: Int, style: Style, codePoint: Int): Boolean {
                if (codePoint == LOGO[0].code) {
                    logo = true
                    return false
                }
                if (codePoint <= 127 && isNameChar(codePoint.toChar())) {
                    // Keep counting long words so neither their prefix nor suffix can match.
                    if (length < word.size) {
                        word[length] = codePoint.toChar()
                        hash = 31 * hash + codePoint
                    }
                    length++
                } else if (length != 0) {
                    endWord()
                    length = 0
                    hash = 0
                }
                // The sink index can restart for each styled run.
                offset += Character.charCount(codePoint)
                return true
            }

            private fun endWord() {
                if (length > word.size) return
                val candidates = buckets.get(hash) ?: return
                for (entry in candidates) {
                    val name = entry.player.name
                    if (name.length != length || name.indices.any { name[it] != word[it] }) continue
                    if (own != null && !own.equals(name, ignoreCase = true)) return
                    if (own == null && !shown(inChat, name, entry.key)) return
                    (found ?: ArrayList<FoundName>().also { found = it }).add(FoundName(entry, offset - length))
                    return
                }
            }

            fun finish(): List<FoundName> {
                if (logo) return emptyList()
                if (length != 0) endWord()
                return found.orEmpty()
            }
        }
    }

    internal class Entry(val key: String, val player: PlayerCustomizer)
    internal class FoundName(val entry: Entry, val start: Int)
    /** What a drawn text held, valid for the list and settings it was found with; [still] is the finished text when its colors stand still. */
    private class Scan(val list: Map<String, PlayerCustomizer>, val mode: String, val inChat: Boolean, val found: List<FoundName>, val still: FormattedCharSequence?)
    /** By the text object itself, gone once the game drops the text. */
    private val scans = WeakHashMap<FormattedCharSequence, Scan>()
}
