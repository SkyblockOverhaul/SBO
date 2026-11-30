package net.sbo.detekt

import dev.detekt.api.Config
import dev.detekt.api.Entity
import dev.detekt.api.Finding
import dev.detekt.api.RequiresAnalysisApi
import dev.detekt.api.Rule
import dev.detekt.api.RuleName
import dev.detekt.api.RuleSet
import dev.detekt.api.RuleSetId
import dev.detekt.api.RuleSetProvider
import org.jetbrains.kotlin.analysis.api.KaSession
import org.jetbrains.kotlin.analysis.api.analyze
import org.jetbrains.kotlin.analysis.api.resolution.successfulConstructorCallOrNull
import org.jetbrains.kotlin.analysis.api.resolution.successfulFunctionCallOrNull
import org.jetbrains.kotlin.analysis.api.resolution.symbol
import org.jetbrains.kotlin.analysis.api.symbols.KaJavaFieldSymbol
import org.jetbrains.kotlin.analysis.api.symbols.KaVariableSymbol
import org.jetbrains.kotlin.analysis.api.types.KaErrorType
import org.jetbrains.kotlin.analysis.api.types.KaFlexibleType
import org.jetbrains.kotlin.analysis.api.types.KaType
import org.jetbrains.kotlin.idea.references.mainReference
import org.jetbrains.kotlin.name.CallableId
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtElement
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtFunction
import org.jetbrains.kotlin.psi.KtImportDirective
import org.jetbrains.kotlin.psi.KtLambdaExpression
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtParenthesizedExpression
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtPropertyDelegate
import org.jetbrains.kotlin.psi.KtPsiUtil
import org.jetbrains.kotlin.psi.KtQualifiedExpression
import org.jetbrains.kotlin.psi.KtSimpleNameExpression
import org.jetbrains.kotlin.psi.KtValueArgument
import org.jetbrains.kotlin.psi.KtValueArgumentList
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType
import org.jetbrains.kotlin.psi.psiUtil.getParentOfType

class SboRuleSetProvider : RuleSetProvider {
    override val ruleSetId = RuleSetId("sbo")
    override fun instance(): RuleSet = RuleSet(ruleSetId, mapOf(
        RuleName("NoWallClockTime") to ::NoWallClockTime,
        RuleName("NoThreadConstructor") to ::NoThreadConstructor,
        RuleName("CloseableUse") to ::CloseableUse,
        RuleName("RegexInFunction") to ::RegexInFunction,
        RuleName("EfficientTextOverloads") to ::EfficientTextOverloads,
        RuleName("PreferAllowGame") to ::PreferAllowGame,
        RuleName("BufferedFileIo") to ::BufferedFileIo,
        RuleName("ConstructorPropertyCouldBeVal") to ::ConstructorPropertyCouldBeVal,
    ))
}

private abstract class CallRule(
    config: Config,
    description: String,
    private val message: String,
    private val matches: (KtCallExpression) -> Boolean,
) : Rule(config, description) {

    override fun visitCallExpression(expression: KtCallExpression) {
        super.visitCallExpression(expression)
        if (matches(expression)) report(Finding(Entity.from(expression), message))
    }
}

private fun callName(call: KtCallExpression) = call.calleeExpression?.text

private fun KaSession.functionId(call: KtCallExpression): CallableId? =
    call.resolveToCall()?.successfulFunctionCallOrNull()?.symbol?.callableId

private val SYSTEM_CURRENT_TIME_MILLIS = CallableId(ClassId.topLevel(FqName("java.lang.System")), Name.identifier("currentTimeMillis"))

private class NoWallClockTime(config: Config) : CallRule(
    config,
    "Disallow System.currentTimeMillis() in favor of System.nanoTime() for elapsed time and TimeUtil.currentTimeMillis() for timestamps.",
    "Use System.nanoTime() when you only need elapsed time. Use TimeUtil.currentTimeMillis() when you need an epoch timestamp.",
    { call -> analyze(call) { functionId(call) == SYSTEM_CURRENT_TIME_MILLIS } },
), RequiresAnalysisApi

private class NoThreadConstructor(config: Config) : CallRule(
    config, "Disallow Thread construction", "Prefer an ExecutorService or Thread.startVirtualThread; suppress this rule for a genuine one-shot thread.",
    ::isThreadConstructionOutsideFactory,
), RequiresAnalysisApi

private val THREAD_CLASS_ID = ClassId.topLevel(FqName("java.lang.Thread"))
private val THREAD_FACTORY_CLASS_ID = ClassId.topLevel(FqName("java.util.concurrent.ThreadFactory"))

private fun isThreadConstructionOutsideFactory(call: KtCallExpression): Boolean = analyze(call) {
    if (constructedClass(call) != THREAD_CLASS_ID) return@analyze false

    // Only consider the nearest function so a Runnable inside a factory is still checked.
    val lambda = call.getParentOfType<KtFunction>(true)?.parent as? KtLambdaExpression
    lambda?.expectedType?.isSubtypeOf(THREAD_FACTORY_CLASS_ID) != true
}

private class RegexInFunction(config: Config) : CallRule(
    config, "Disallow compiling Regex inside functions", "Move this Regex into a property so it is compiled once.",
    ::isRepeatedRegexCompilation,
), RequiresAnalysisApi

private val REGEX_CLASS_ID = ClassId.topLevel(FqName("kotlin.text.Regex"))
private val KOTLIN_LAZY = CallableId(FqName("kotlin"), Name.identifier("lazy"))

private fun isRepeatedRegexCompilation(call: KtCallExpression): Boolean {
    val function = call.getParentOfType<KtFunction>(true) ?: return false
    return analyze(call) {
        constructedClass(call) == REGEX_CLASS_ID && !isLazyPropertyInitializer(function)
    }
}

private fun KaSession.isLazyPropertyInitializer(function: KtFunction): Boolean {
    val lambda = function.parent as? KtLambdaExpression ?: return false
    val factory = lambda.getParentOfType<KtCallExpression>(true) ?: return false
    if (factory.valueArguments.none { it.getArgumentExpression() == lambda }) return false
    val initializer = factory.withReceiver()
    val property = when (val parent = initializer.parent) {
        is KtProperty -> parent
        is KtPropertyDelegate -> parent.parent as? KtProperty
        else -> null
    } ?: return false
    return !property.isLocal && !property.isVar && functionId(factory) == KOTLIN_LAZY
}

private class CloseableUse(config: Config) : CallRule(
    config, "Require Kotlin use for closeable values", "Wrap AutoCloseable/Closeable resources in Kotlin's .use block.",
    ::needsUse,
), RequiresAnalysisApi

private val RESOURCE_FACTORY_NAMES = setOf(
    "newBufferedReader", "newBufferedWriter", "newInputStream", "newOutputStream", "newByteChannel",
    "openStream", "inputStream", "outputStream", "reader", "writer", "bufferedReader", "bufferedWriter",
)

private val AUTO_CLOSEABLE_CLASS_ID = ClassId.topLevel(FqName("java.lang.AutoCloseable"))
private val BYTE_ARRAY_INPUT_STREAM_CLASS_ID = ClassId.topLevel(FqName("java.io.ByteArrayInputStream"))
private val KOTLIN_INPUT_STREAM = CallableId(FqName("kotlin.io"), Name.identifier("inputStream"))
private val KOTLIN_USE = setOf(
    CallableId(FqName("kotlin.io"), Name.identifier("use")),
    CallableId(FqName("kotlin"), Name.identifier("use")),
)

private fun needsUse(call: KtCallExpression): Boolean {
    if (callName(call) !in RESOURCE_FACTORY_NAMES) return false
    return analyze(call) {
        val type = call.expressionType ?: return@analyze false
        if (!isCloseable(type)) return@analyze false
        // The stdlib's ByteArray.inputStream() creates a memory-only stream whose close() is a no-op.
        val concreteType = (type as? KaFlexibleType)?.lowerBound ?: type
        if (concreteType.expandedSymbol?.classId == BYTE_ARRAY_INPUT_STREAM_CLASS_ID && functionId(call) == KOTLIN_INPUT_STREAM) {
            return@analyze false
        }
        !isInsideUse(call)
    }
}

private fun KaSession.isInsideUse(call: KtCallExpression): Boolean {
    var expression = call.withReceiver()
    while (true) {
        when (val parent = expression.parent) {
            is KtParenthesizedExpression -> expression = parent
            is KtQualifiedExpression -> {
                if (parent.receiverExpression != expression) return false
                val selector = parent.selectorExpression as? KtCallExpression ?: return false
                if (functionId(selector) in KOTLIN_USE) return true
                val type = selector.expressionType ?: return false
                if (!isCloseable(type)) return false
                expression = parent
            }
            else -> return false
        }
    }
}

private fun KaSession.isCloseable(type: KaType): Boolean =
    type.withNullability(false).isSubtypeOf(AUTO_CLOSEABLE_CLASS_ID)

private fun KtCallExpression.withReceiver(): KtExpression =
    (parent as? KtQualifiedExpression)?.takeIf { it.selectorExpression == this } ?: this

private class EfficientTextOverloads(config: Config) : CallRule(
    config,
    "Reuse visual-order text when drawing or measuring displayed text",
    "Pass an existing or cached FormattedCharSequence and cache widths when measuring repeatedly. Use Font.width(String) directly for one-off string measurements.",
    ::usesInefficientTextOverload,
), RequiresAnalysisApi

private val FORMATTED_CHAR_SEQUENCE = ClassId.topLevel(FqName("net.minecraft.util.FormattedCharSequence"))
private val FONT_WIDTH = CallableId(ClassId.topLevel(FqName("net.minecraft.client.gui.Font")), Name.identifier("width"))
private val GRAPHICS_TEXT = CallableId(ClassId.topLevel(FqName("net.minecraft.client.gui.GuiGraphicsExtractor")), Name.identifier("text"))
private val UNORDERED_TEXT_TYPES = setOf(
    ClassId.topLevel(FqName("kotlin.String")),
    ClassId.topLevel(FqName("net.minecraft.network.chat.Component")),
    ClassId.topLevel(FqName("net.minecraft.network.chat.FormattedText")),
)

private fun usesInefficientTextOverload(call: KtCallExpression): Boolean {
    val name = callName(call)
    if (name != "width" && name != "text") return false
    return analyze(call) {
        val resolved = call.resolveToCall()?.successfulFunctionCallOrNull() ?: return@analyze false
        val textIndex = when (resolved.symbol.callableId) {
            FONT_WIDTH -> 0
            GRAPHICS_TEXT -> 1
            else -> return@analyze false
        }
        val parameter = resolved.signature.valueParameters.getOrNull(textIndex) ?: return@analyze false
        val type = parameter.returnType
        val concreteType = (type as? KaFlexibleType)?.lowerBound ?: type
        if (concreteType.expandedSymbol?.classId !in UNORDERED_TEXT_TYPES) return@analyze false
        val argument = resolved.valueArgumentMapping.entries.firstOrNull { it.value.symbol == parameter.symbol }?.key
            ?: return@analyze false
        isNotFormattedSequence(argument)
    }
}

private fun KaSession.isNotFormattedSequence(argument: KtExpression): Boolean {
    val type = argument.expressionType ?: return false
    return type !is KaErrorType && !type.withNullability(false).isSubtypeOf(FORMATTED_CHAR_SEQUENCE)
}

private val GAME_EVENT = CallableId(
    ClassId.topLevel(FqName("net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents")),
    Name.identifier("GAME"),
)

private class PreferAllowGame(config: Config) : Rule(
    config, "Listen for game messages before cancellation",
), RequiresAnalysisApi {
    private var gameNames = setOf("GAME")

    override fun visitKtFile(file: KtFile) {
        gameNames = setOf("GAME") + file.importDirectives.mapNotNull { directive ->
            directive.aliasName?.takeIf { directive.importedFqName == GAME_EVENT.asSingleFqName() }
        }
        super.visitKtFile(file)
    }

    override fun visitSimpleNameExpression(expression: KtSimpleNameExpression) {
        super.visitSimpleNameExpression(expression)
        val reference = expression as? KtNameReferenceExpression ?: return
        if (reference.getReferencedName() !in gameNames || reference.getParentOfType<KtImportDirective>(true) != null) return
        val isGame = analyze(reference) { (reference.mainReference.resolveToSymbol() as? KaJavaFieldSymbol)?.callableId == GAME_EVENT }
        if (isGame) {
            report(Finding(
                Entity.from(reference),
                "Use ClientReceiveMessageEvents.ALLOW_GAME to receive messages even if another mod cancels them. Return true for a listener that only observes.",
            ))
        }
    }
}

private val FILE_READER = ClassId.topLevel(FqName("java.io.FileReader"))
private val FILE_WRITER = ClassId.topLevel(FqName("java.io.FileWriter"))
private val BUFFERED_READER = ClassId.topLevel(FqName("java.io.BufferedReader"))
private val BUFFERED_WRITER = ClassId.topLevel(FqName("java.io.BufferedWriter"))
private val KOTLIN_BUFFERED = CallableId(FqName("kotlin.io"), Name.identifier("buffered"))

private class BufferedFileIo(config: Config) : CallRule(
    config,
    "Avoid unbuffered FileReader and FileWriter",
    "Use Files.readString() or Files.writeString() for whole-file operations, or wrap the reader or writer in a BufferedReader or BufferedWriter.",
    ::usesUnbufferedFileIo,
), RequiresAnalysisApi

private fun usesUnbufferedFileIo(call: KtCallExpression): Boolean = analyze(call) {
    val buffer = when (constructedClass(call)) {
        FILE_READER -> BUFFERED_READER
        FILE_WRITER -> BUFFERED_WRITER
        else -> return@analyze false
    }
    val value = call.withReceiver().includingParentheses()
    if (isBuffered(value, buffer)) return@analyze false

    val local = (value.parent as? KtProperty)?.takeIf { it.isLocal && !it.isVar && it.initializer == value }
    local == null || !onlyUsedWithBuffer(local.containingKtFile, local.symbol, buffer)
}

private fun KaSession.constructedClass(call: KtCallExpression): ClassId? =
    call.resolveToCall()?.successfulConstructorCallOrNull()?.symbol?.returnType?.expandedSymbol?.classId

private tailrec fun KtExpression.includingParentheses(): KtExpression {
    val parent = parent as? KtParenthesizedExpression ?: return this
    return parent.includingParentheses()
}

private fun KaSession.isBuffered(value: KtExpression, buffer: ClassId): Boolean {
    when (val parent = value.parent) {
        is KtValueArgument -> {
            val wrapper = (parent.parent as? KtValueArgumentList)?.parent as? KtCallExpression ?: return false
            return constructedClass(wrapper) == buffer
        }
        is KtQualifiedExpression -> {
            if (parent.receiverExpression != value) return false
            val selector = parent.selectorExpression as? KtCallExpression ?: return false
            val id = functionId(selector)
            if (id == KOTLIN_BUFFERED) return true
            if (id !in KOTLIN_USE) return false
            val argument = selector.valueArguments.singleOrNull()?.getArgumentExpression()
            val lambda = KtPsiUtil.deparenthesize(argument) as? KtLambdaExpression ?: return false
            val parameter = lambda.functionLiteral.symbol.valueParameters.singleOrNull() ?: return false
            return onlyUsedWithBuffer(lambda, parameter, buffer)
        }
        else -> return false
    }
}

private fun KaSession.onlyUsedWithBuffer(scope: KtElement, symbol: KaVariableSymbol, buffer: ClassId): Boolean {
    val uses = scope.collectDescendantsOfType<KtNameReferenceExpression> {
        it.getReferencedNameAsName() == symbol.name && it.mainReference.resolveToSymbol() == symbol
    }
    return uses.isNotEmpty() && uses.all { isBuffered(it.includingParentheses(), buffer) }
}
