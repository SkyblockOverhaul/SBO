package net.sbo.detekt;

import com.intellij.psi.util.PsiTreeUtil;
import dev.detekt.api.Config;
import dev.detekt.api.Entity;
import dev.detekt.api.Finding;
import dev.detekt.api.RequiresAnalysisApi;
import dev.detekt.api.Rule;
import dev.detekt.api.RuleName;
import dev.detekt.api.RuleSet;
import dev.detekt.api.RuleSetId;
import dev.detekt.api.RuleSetProvider;
import kotlin.jvm.functions.Function1;
import org.jetbrains.kotlin.analysis.api.KaSession;
import org.jetbrains.kotlin.analysis.api.resolution.KaFunctionCall;
import org.jetbrains.kotlin.analysis.api.symbols.KaJavaFieldSymbol;
import org.jetbrains.kotlin.analysis.api.symbols.KaVariableSymbol;
import org.jetbrains.kotlin.analysis.api.types.KaErrorType;
import org.jetbrains.kotlin.analysis.api.types.KaFlexibleType;
import org.jetbrains.kotlin.analysis.api.types.KaType;
import org.jetbrains.kotlin.name.CallableId;
import org.jetbrains.kotlin.name.ClassId;
import org.jetbrains.kotlin.name.FqName;
import org.jetbrains.kotlin.name.Name;
import org.jetbrains.kotlin.psi.KtCallExpression;
import org.jetbrains.kotlin.psi.KtElement;
import org.jetbrains.kotlin.psi.KtExpression;
import org.jetbrains.kotlin.psi.KtFile;
import org.jetbrains.kotlin.psi.KtFunction;
import org.jetbrains.kotlin.psi.KtImportDirective;
import org.jetbrains.kotlin.psi.KtLambdaExpression;
import org.jetbrains.kotlin.psi.KtNameReferenceExpression;
import org.jetbrains.kotlin.psi.KtParenthesizedExpression;
import org.jetbrains.kotlin.psi.KtProperty;
import org.jetbrains.kotlin.psi.KtPropertyDelegate;
import org.jetbrains.kotlin.psi.KtPsiUtil;
import org.jetbrains.kotlin.psi.KtQualifiedExpression;
import org.jetbrains.kotlin.psi.KtSimpleNameExpression;
import org.jetbrains.kotlin.psi.KtValueArgument;
import org.jetbrains.kotlin.psi.KtValueArgumentList;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import static org.jetbrains.kotlin.analysis.api.AnalyzeKt.analyze;
import static org.jetbrains.kotlin.analysis.api.components.KaSubtypingErrorTypePolicy.STRICT;
import static org.jetbrains.kotlin.analysis.api.resolution.KaCallInfoKt.successfulConstructorCallOrNull;
import static org.jetbrains.kotlin.analysis.api.resolution.KaCallInfoKt.successfulFunctionCallOrNull;
import static org.jetbrains.kotlin.analysis.api.resolution.KaCallKt.getSymbol;
import static org.jetbrains.kotlin.idea.references.ReferenceUtilsKt.getMainReference;

public final class SboRuleSetProvider implements RuleSetProvider {
    private static final RuleSetId RULE_SET_ID = new RuleSetId("sbo");
    private static final CallableId SYSTEM_CURRENT_TIME_MILLIS = methodId("java.lang.System", "currentTimeMillis");
    private static final ClassId THREAD_CLASS_ID = classId("java.lang.Thread");
    private static final ClassId THREAD_FACTORY_CLASS_ID = classId("java.util.concurrent.ThreadFactory");
    private static final ClassId REGEX_CLASS_ID = classId("kotlin.text.Regex");
    private static final CallableId KOTLIN_LAZY = functionId("kotlin", "lazy");
    private static final Set<String> RESOURCE_FACTORY_NAMES = Set.of(
            "newBufferedReader", "newBufferedWriter", "newInputStream", "newOutputStream", "newByteChannel",
            "openStream", "inputStream", "outputStream", "reader", "writer", "bufferedReader", "bufferedWriter");
    private static final ClassId AUTO_CLOSEABLE_CLASS_ID = classId("java.lang.AutoCloseable");
    private static final ClassId BYTE_ARRAY_INPUT_STREAM_CLASS_ID = classId("java.io.ByteArrayInputStream");
    private static final CallableId KOTLIN_INPUT_STREAM = functionId("kotlin.io", "inputStream");
    private static final Set<CallableId> KOTLIN_USE = Set.of(functionId("kotlin.io", "use"), functionId("kotlin", "use"));
    private static final ClassId FORMATTED_CHAR_SEQUENCE = classId("net.minecraft.util.FormattedCharSequence");
    private static final CallableId FONT_WIDTH = methodId("net.minecraft.client.gui.Font", "width");
    private static final CallableId GRAPHICS_TEXT = methodId("net.minecraft.client.gui.GuiGraphicsExtractor", "text");
    private static final Set<ClassId> UNORDERED_TEXT_TYPES = Set.of(
            classId("kotlin.String"), classId("net.minecraft.network.chat.Component"), classId("net.minecraft.network.chat.FormattedText"));
    private static final CallableId GAME_EVENT = methodId("net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents", "GAME");
    private static final ClassId FILE_READER = classId("java.io.FileReader");
    private static final ClassId FILE_WRITER = classId("java.io.FileWriter");
    private static final ClassId BUFFERED_READER = classId("java.io.BufferedReader");
    private static final ClassId BUFFERED_WRITER = classId("java.io.BufferedWriter");
    private static final CallableId KOTLIN_BUFFERED = functionId("kotlin.io", "buffered");

    @Override
    public RuleSetId getRuleSetId() {
        return RULE_SET_ID;
    }

    @Override
    public RuleSet instance() {
        Map<RuleName, Function1<Config, Rule>> rules = new LinkedHashMap<>();
        rules.put(new RuleName("NoWallClockTime"), NoWallClockTime::new);
        rules.put(new RuleName("NoThreadConstructor"), NoThreadConstructor::new);
        rules.put(new RuleName("CloseableUse"), CloseableUse::new);
        rules.put(new RuleName("RegexInFunction"), RegexInFunction::new);
        rules.put(new RuleName("EfficientTextOverloads"), EfficientTextOverloads::new);
        rules.put(new RuleName("PreferAllowGame"), PreferAllowGame::new);
        rules.put(new RuleName("BufferedFileIo"), BufferedFileIo::new);
        rules.put(new RuleName("ConstructorPropertyCouldBeVal"), ConstructorPropertyCouldBeVal::new);
        return new RuleSet(RULE_SET_ID, rules);
    }

    private abstract static class CallRule extends Rule implements RequiresAnalysisApi {
        private final String message;
        private final Predicate<KtCallExpression> matches;

        CallRule(Config config, String description, String message, Predicate<KtCallExpression> matches) {
            super(config, description, null);
            this.message = message;
            this.matches = matches;
        }

        @Override
        public void visitCallExpression(KtCallExpression expression) {
            super.visitCallExpression(expression);
            if (matches.test(expression)) report(new Finding(Entity.Companion.from(expression, 0), message, List.of(), List.of()));
        }
    }

    private static class NoWallClockTime extends CallRule {
        NoWallClockTime(Config config) {
            super(config,
                    "Disallow System.currentTimeMillis() in favor of System.nanoTime() for elapsed time and TimeUtil.currentTimeMillis() for timestamps.",
                    "Use System.nanoTime() when you only need elapsed time. Use TimeUtil.currentTimeMillis() when you need an epoch timestamp.",
                    call -> analyze(call, session -> SYSTEM_CURRENT_TIME_MILLIS.equals(functionId(session, call))));
        }
    }

    private static class NoThreadConstructor extends CallRule {
        NoThreadConstructor(Config config) {
            super(config, "Disallow Thread construction",
                    "Prefer an ExecutorService or Thread.startVirtualThread; suppress this rule for a genuine one-shot thread.",
                    SboRuleSetProvider::isThreadConstructionOutsideFactory);
        }
    }

    private static boolean isThreadConstructionOutsideFactory(KtCallExpression call) {
        return analyze(call, session -> {
            if (!THREAD_CLASS_ID.equals(constructedClass(session, call))) return false;
            // Only consider the nearest function so a Runnable inside a factory is still checked.
            var function = PsiTreeUtil.getParentOfType(call, KtFunction.class, true);
            if (function == null || !(function.getParent() instanceof KtLambdaExpression lambda)) return true;
            var type = session.getExpectedType(lambda);
            return type == null || !session.isSubtypeOf(type, THREAD_FACTORY_CLASS_ID, STRICT);
        });
    }

    private static class RegexInFunction extends CallRule {
        RegexInFunction(Config config) {
            super(config, "Disallow compiling Regex inside functions", "Move this Regex into a property so it is compiled once.",
                    SboRuleSetProvider::isRepeatedRegexCompilation);
        }
    }

    private static boolean isRepeatedRegexCompilation(KtCallExpression call) {
        var function = PsiTreeUtil.getParentOfType(call, KtFunction.class, true);
        if (function == null) return false;
        return analyze(call, session -> REGEX_CLASS_ID.equals(constructedClass(session, call))
                && !isLazyPropertyInitializer(session, function));
    }

    private static boolean isLazyPropertyInitializer(KaSession session, KtFunction function) {
        if (!(function.getParent() instanceof KtLambdaExpression lambda)) return false;
        var factory = PsiTreeUtil.getParentOfType(lambda, KtCallExpression.class, true);
        if (factory == null || factory.getValueArguments().stream().noneMatch(argument -> lambda.equals(argument.getArgumentExpression()))) {
            return false;
        }
        var parent = withReceiver(factory).getParent();
        if (parent instanceof KtPropertyDelegate delegate) parent = delegate.getParent();
        return parent instanceof KtProperty property && !property.isLocal() && !property.isVar()
                && KOTLIN_LAZY.equals(functionId(session, factory));
    }

    private static class CloseableUse extends CallRule {
        CloseableUse(Config config) {
            super(config, "Require Kotlin use for closeable values", "Wrap AutoCloseable/Closeable resources in Kotlin's .use block.",
                    SboRuleSetProvider::needsUse);
        }
    }

    private static boolean needsUse(KtCallExpression call) {
        String name = callName(call);
        if (name == null || !RESOURCE_FACTORY_NAMES.contains(name)) return false;
        return analyze(call, session -> {
            var type = session.getExpressionType(call);
            if (type == null || !isCloseable(session, type)) return false;
            // The stdlib's ByteArray.inputStream() creates a memory-only stream whose close() is a no-op.
            if (BYTE_ARRAY_INPUT_STREAM_CLASS_ID.equals(expandedClassId(session, lowerBound(type)))
                    && KOTLIN_INPUT_STREAM.equals(functionId(session, call))) return false;
            return !isInsideUse(session, call);
        });
    }

    private static boolean isInsideUse(KaSession session, KtCallExpression call) {
        KtExpression expression = withReceiver(call);
        while (true) {
            switch (expression.getParent()) {
                case KtParenthesizedExpression parentheses -> expression = parentheses;
                case KtQualifiedExpression qualified -> {
                    if (!qualified.getReceiverExpression().equals(expression)
                            || !(qualified.getSelectorExpression() instanceof KtCallExpression selector)) return false;
                    var id = functionId(session, selector);
                    if (id != null && KOTLIN_USE.contains(id)) return true;
                    var type = session.getExpressionType(selector);
                    if (type == null || !isCloseable(session, type)) return false;
                    expression = qualified;
                }
                case null, default -> { return false; }
            }
        }
    }

    private static boolean isCloseable(KaSession session, KaType type) {
        return session.isSubtypeOf(session.withNullability(type, false), AUTO_CLOSEABLE_CLASS_ID, STRICT);
    }

    private static class EfficientTextOverloads extends CallRule {
        EfficientTextOverloads(Config config) {
            super(config, "Reuse visual-order text when drawing or measuring displayed text",
                    "Pass an existing or cached FormattedCharSequence and cache widths when measuring repeatedly. Use Font.width(String) directly for one-off string measurements.",
                    SboRuleSetProvider::usesInefficientTextOverload);
        }
    }

    private static boolean usesInefficientTextOverload(KtCallExpression call) {
        String name = callName(call);
        if (!"width".equals(name) && !"text".equals(name)) return false;
        return analyze(call, session -> {
            var resolved = resolvedFunction(session, call);
            if (resolved == null) return false;
            var id = getSymbol(resolved).getCallableId();
            int textIndex;
            if (FONT_WIDTH.equals(id)) textIndex = 0;
            else if (GRAPHICS_TEXT.equals(id)) textIndex = 1;
            else return false;

            var parameters = resolved.getSignature().getValueParameters();
            if (textIndex >= parameters.size()) return false;
            var parameter = parameters.get(textIndex);
            var classId = expandedClassId(session, lowerBound(parameter.getReturnType()));
            if (classId == null || !UNORDERED_TEXT_TYPES.contains(classId)) return false;
            for (var entry : resolved.getValueArgumentMapping().entrySet()) {
                if (entry.getValue().getSymbol().equals(parameter.getSymbol())) {
                    var type = session.getExpressionType(entry.getKey());
                    return type != null && !(type instanceof KaErrorType)
                            && !session.isSubtypeOf(session.withNullability(type, false), FORMATTED_CHAR_SEQUENCE, STRICT);
                }
            }
            return false;
        });
    }

    private static class PreferAllowGame extends Rule implements RequiresAnalysisApi {
        private final Set<String> gameNames = new HashSet<>(Set.of("GAME"));

        PreferAllowGame(Config config) {
            super(config, "Listen for game messages before cancellation", null);
        }

        @Override
        public void visitKtFile(KtFile file) {
            gameNames.clear();
            gameNames.add("GAME");
            for (var directive : file.getImportDirectives()) {
                String alias = directive.getAliasName();
                if (alias != null && GAME_EVENT.asSingleFqName().equals(directive.getImportedFqName())) gameNames.add(alias);
            }
            super.visitKtFile(file);
        }

        @Override
        public void visitSimpleNameExpression(KtSimpleNameExpression expression) {
            super.visitSimpleNameExpression(expression);
            if (!(expression instanceof KtNameReferenceExpression reference) || !gameNames.contains(reference.getReferencedName())
                    || PsiTreeUtil.getParentOfType(reference, KtImportDirective.class, true) != null) return;
            boolean isGame = analyze(reference, session -> session.resolveToSymbol(getMainReference(reference)) instanceof KaJavaFieldSymbol field
                    && GAME_EVENT.equals(field.getCallableId()));
            if (isGame) {
                report(new Finding(Entity.Companion.from(reference, 0),
                        "Use ClientReceiveMessageEvents.ALLOW_GAME to receive messages even if another mod cancels them. Return true for a listener that only observes.",
                        List.of(), List.of()));
            }
        }
    }

    private static class BufferedFileIo extends CallRule {
        BufferedFileIo(Config config) {
            super(config, "Avoid unbuffered FileReader and FileWriter",
                    "Use Files.readString() or Files.writeString() for whole-file operations, or wrap the reader or writer in a BufferedReader or BufferedWriter.",
                    SboRuleSetProvider::usesUnbufferedFileIo);
        }
    }

    private static boolean usesUnbufferedFileIo(KtCallExpression call) {
        return analyze(call, session -> {
            var constructed = constructedClass(session, call);
            ClassId buffer;
            if (FILE_READER.equals(constructed)) buffer = BUFFERED_READER;
            else if (FILE_WRITER.equals(constructed)) buffer = BUFFERED_WRITER;
            else return false;

            var value = includingParentheses(withReceiver(call));
            if (isBuffered(session, value, buffer)) return false;
            if (value.getParent() instanceof KtProperty local && local.isLocal() && !local.isVar() && value.equals(local.getInitializer())) {
                return !onlyUsedWithBuffer(session, local.getContainingKtFile(), session.getSymbol(local), buffer);
            }
            return true;
        });
    }

    private static boolean isBuffered(KaSession session, KtExpression value, ClassId buffer) {
        if (value.getParent() instanceof KtValueArgument argument) {
            return argument.getParent() instanceof KtValueArgumentList arguments
                    && arguments.getParent() instanceof KtCallExpression wrapper
                    && buffer.equals(constructedClass(session, wrapper));
        }
        if (!(value.getParent() instanceof KtQualifiedExpression qualified) || !qualified.getReceiverExpression().equals(value)
                || !(qualified.getSelectorExpression() instanceof KtCallExpression selector)) return false;
        var id = functionId(session, selector);
        if (KOTLIN_BUFFERED.equals(id)) return true;
        if (id == null || !KOTLIN_USE.contains(id)) return false;
        var arguments = selector.getValueArguments();
        if (arguments.size() != 1
                || !(KtPsiUtil.deparenthesize(arguments.getFirst().getArgumentExpression()) instanceof KtLambdaExpression lambda)) return false;
        var parameters = session.getSymbol(lambda.getFunctionLiteral()).getValueParameters();
        return parameters.size() == 1 && onlyUsedWithBuffer(session, lambda, parameters.getFirst(), buffer);
    }

    private static boolean onlyUsedWithBuffer(KaSession session, KtElement scope, KaVariableSymbol symbol, ClassId buffer) {
        List<KtNameReferenceExpression> uses = new ArrayList<>();
        PsiTreeUtil.processElements(scope, KtNameReferenceExpression.class, reference -> {
            if (reference.getReferencedNameAsName().equals(symbol.getName())
                    && symbol.equals(session.resolveToSymbol(getMainReference(reference)))) uses.add(reference);
            return true;
        });
        return !uses.isEmpty() && uses.stream().allMatch(use -> isBuffered(session, includingParentheses(use), buffer));
    }

    private static String callName(KtCallExpression call) {
        var callee = call.getCalleeExpression();
        return callee == null ? null : callee.getText();
    }

    private static KaFunctionCall<?> resolvedFunction(KaSession session, KtCallExpression call) {
        var resolved = session.resolveToCall(call);
        return resolved == null ? null : successfulFunctionCallOrNull(resolved);
    }

    private static CallableId functionId(KaSession session, KtCallExpression call) {
        var resolved = resolvedFunction(session, call);
        return resolved == null ? null : getSymbol(resolved).getCallableId();
    }

    private static ClassId constructedClass(KaSession session, KtCallExpression call) {
        var resolved = session.resolveToCall(call);
        var constructor = resolved == null ? null : successfulConstructorCallOrNull(resolved);
        return constructor == null ? null : expandedClassId(session, getSymbol(constructor).getReturnType());
    }

    private static KaType lowerBound(KaType type) {
        return type instanceof KaFlexibleType flexible ? flexible.getLowerBound() : type;
    }

    private static ClassId expandedClassId(KaSession session, KaType type) {
        var symbol = session.getExpandedSymbol(type);
        return symbol == null ? null : symbol.getClassId();
    }

    private static ClassId classId(String name) {
        return ClassId.topLevel(new FqName(name));
    }

    private static CallableId methodId(String owner, String name) {
        return new CallableId(classId(owner), Name.identifier(name));
    }

    private static CallableId functionId(String pkg, String name) {
        return new CallableId(new FqName(pkg), Name.identifier(name));
    }

    private static KtExpression withReceiver(KtCallExpression call) {
        return call.getParent() instanceof KtQualifiedExpression qualified && call.equals(qualified.getSelectorExpression()) ? qualified : call;
    }

    private static KtExpression includingParentheses(KtExpression expression) {
        while (expression.getParent() instanceof KtParenthesizedExpression parentheses) expression = parentheses;
        return expression;
    }
}
