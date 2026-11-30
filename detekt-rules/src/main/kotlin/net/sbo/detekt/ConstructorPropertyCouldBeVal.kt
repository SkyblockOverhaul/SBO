package net.sbo.detekt

import com.intellij.openapi.util.Key
import dev.detekt.api.Config
import dev.detekt.api.DetektVisitor
import dev.detekt.api.Entity
import dev.detekt.api.FileProcessListener
import dev.detekt.api.Finding
import dev.detekt.api.RequiresAnalysisApi
import dev.detekt.api.Rule
import org.jetbrains.kotlin.analysis.api.analyze
import org.jetbrains.kotlin.analysis.api.symbols.KaValueParameterSymbol
import org.jetbrains.kotlin.idea.references.mainReference
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtBinaryExpression
import org.jetbrains.kotlin.psi.KtCallableReferenceExpression
import org.jetbrains.kotlin.psi.KtClass
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtParameter
import org.jetbrains.kotlin.psi.KtPrimaryConstructor
import org.jetbrains.kotlin.psi.KtPsiUtil
import org.jetbrains.kotlin.psi.KtQualifiedExpression
import org.jetbrains.kotlin.psi.KtUnaryExpression

private val POSSIBLE_WRITES = Key.create<Map<String, List<KtNameReferenceExpression>>>("sbo.constructorPropertyWrites")

/** Build the index before Detekt visits files in parallel. Resolve names only for actual candidates. */
class ConstructorPropertyWriteIndex : FileProcessListener {
    override val id = "sbo.ConstructorPropertyWriteIndex"

    override fun onStart(files: List<KtFile>) {
        val writes = mutableMapOf<String, MutableList<KtNameReferenceExpression>>()
        val visitor = object : DetektVisitor() {
            override fun visitBinaryExpression(expression: KtBinaryExpression) {
                super.visitBinaryExpression(expression)
                if (expression.operationToken in KtTokens.ALL_ASSIGNMENTS) record(expression.left)
            }

            override fun visitUnaryExpression(expression: KtUnaryExpression) {
                super.visitUnaryExpression(expression)
                if (expression.operationToken == KtTokens.PLUSPLUS || expression.operationToken == KtTokens.MINUSMINUS) {
                    record(expression.baseExpression)
                }
            }

            override fun visitCallableReferenceExpression(expression: KtCallableReferenceExpression) {
                super.visitCallableReferenceExpression(expression)
                // A property reference may be used as a KMutableProperty even when there's no direct assignment.
                record(expression.callableReference)
            }

            private fun record(target: KtExpression?) {
                val reference = when (val expression = KtPsiUtil.deparenthesize(target)) {
                    is KtQualifiedExpression -> expression.selectorExpression
                    else -> expression
                } as? KtNameReferenceExpression ?: return
                writes.getOrPut(reference.getReferencedName(), ::mutableListOf).add(reference)
            }
        }
        files.forEach { it.accept(visitor) }
        files.forEach { it.putUserData(POSSIBLE_WRITES, writes) }
    }
}

internal class ConstructorPropertyCouldBeVal(config: Config) : Rule(
    config, "Prefer val for data class constructor properties that are never written in the analyzed sources.",
), RequiresAnalysisApi {
    override fun visitParameter(parameter: KtParameter) {
        super.visitParameter(parameter)
        if (!parameter.isMutable || !parameter.hasValOrVar() || parameter.hasModifier(KtTokens.OVERRIDE_KEYWORD)) return
        val constructor = parameter.parent.parent as? KtPrimaryConstructor ?: return
        val owner = constructor.getContainingClassOrObject() as? KtClass ?: return
        if (!owner.isData() || owner.annotationEntries.isNotEmpty() || parameter.annotationEntries.isNotEmpty()) return

        val file = parameter.containingKtFile
        // Shared properties can be written by consumers outside this analysis run.
        if (file.fileAnnotationList?.annotationEntries?.any { it.shortName?.asString() == "CommonCode" } == true) return
        val writes = file.getUserData(POSSIBLE_WRITES) ?: return
        val candidateWrites = writes[parameter.name].orEmpty()
        val canBeVal = analyze(parameter) {
            val property = (parameter.symbol as? KaValueParameterSymbol)?.generatedPrimaryConstructorProperty
                ?: return@analyze false
            candidateWrites.none { reference ->
                val targets = reference.mainReference.resolveToSymbols()
                targets.isEmpty() || property in targets
            }
        }
        if (canBeVal) {
            report(Finding(Entity.from(parameter), "Constructor property '${parameter.name}' is never written in the analyzed Kotlin sources and can be a val."))
        }
    }
}
