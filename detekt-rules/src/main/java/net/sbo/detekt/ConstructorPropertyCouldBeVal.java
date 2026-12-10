package net.sbo.detekt;

import dev.detekt.api.Config;
import dev.detekt.api.Entity;
import dev.detekt.api.Finding;
import dev.detekt.api.RequiresAnalysisApi;
import dev.detekt.api.Rule;
import org.jetbrains.kotlin.analysis.api.symbols.KaValueParameterSymbol;
import org.jetbrains.kotlin.lexer.KtTokens;
import org.jetbrains.kotlin.psi.KtClass;
import org.jetbrains.kotlin.psi.KtParameter;
import org.jetbrains.kotlin.psi.KtPrimaryConstructor;

import java.util.List;

import static org.jetbrains.kotlin.analysis.api.AnalyzeKt.analyze;
import static org.jetbrains.kotlin.idea.references.ReferenceUtilsKt.getMainReference;

final class ConstructorPropertyCouldBeVal extends Rule implements RequiresAnalysisApi {
    ConstructorPropertyCouldBeVal(Config config) {
        super(config, "Prefer val for data class constructor properties that are never written in the analyzed sources.", null);
    }

    @Override
    public void visitParameter(KtParameter parameter) {
        super.visitParameter(parameter);
        if (!parameter.isMutable() || !parameter.hasValOrVar() || parameter.hasModifier(KtTokens.OVERRIDE_KEYWORD)) return;
        if (!(parameter.getParent().getParent() instanceof KtPrimaryConstructor constructor)) return;
        if (!(constructor.getContainingClassOrObject() instanceof KtClass owner)) return;
        if (!owner.isData() || !owner.getAnnotationEntries().isEmpty() || !parameter.getAnnotationEntries().isEmpty()) return;

        var file = parameter.getContainingKtFile();
        // Shared properties can be written by consumers outside this analysis run.
        var annotations = file.getFileAnnotationList();
        if (annotations != null && annotations.getAnnotationEntries().stream().anyMatch(annotation -> {
            var name = annotation.getShortName();
            return name != null && name.asString().equals("CommonCode");
        })) return;

        var writes = file.getUserData(ConstructorPropertyWriteIndex.POSSIBLE_WRITES);
        if (writes == null) return;
        var candidateWrites = writes.getOrDefault(parameter.getName(), List.of());
        boolean canBeVal = analyze(parameter, session -> {
            if (!(session.getSymbol(parameter) instanceof KaValueParameterSymbol symbol)) return false;
            var property = symbol.getGeneratedPrimaryConstructorProperty();
            if (property == null) return false;
            for (var reference : candidateWrites) {
                var targets = session.resolveToSymbols(getMainReference(reference));
                if (targets.isEmpty() || targets.contains(property)) return false;
            }
            return true;
        });
        if (canBeVal) {
            report(new Finding(Entity.Companion.from(parameter, 0), "Constructor property '" + parameter.getName()
                    + "' is never written in the analyzed Kotlin sources and can be a val.", List.of(), List.of()));
        }
    }
}
