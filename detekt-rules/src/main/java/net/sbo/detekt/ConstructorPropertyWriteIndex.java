package net.sbo.detekt;

import com.intellij.openapi.util.Key;
import dev.detekt.api.DetektVisitor;
import dev.detekt.api.FileProcessListener;
import org.jetbrains.kotlin.lexer.KtTokens;
import org.jetbrains.kotlin.psi.KtBinaryExpression;
import org.jetbrains.kotlin.psi.KtCallableReferenceExpression;
import org.jetbrains.kotlin.psi.KtExpression;
import org.jetbrains.kotlin.psi.KtFile;
import org.jetbrains.kotlin.psi.KtNameReferenceExpression;
import org.jetbrains.kotlin.psi.KtPsiUtil;
import org.jetbrains.kotlin.psi.KtQualifiedExpression;
import org.jetbrains.kotlin.psi.KtUnaryExpression;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Build the index before Detekt visits files in parallel. Resolve names only for actual candidates. */
public final class ConstructorPropertyWriteIndex implements FileProcessListener {
    static final Key<Map<String, List<KtNameReferenceExpression>>> POSSIBLE_WRITES = Key.create("sbo.constructorPropertyWrites");

    @Override
    public String getId() {
        return "sbo.ConstructorPropertyWriteIndex";
    }

    @Override
    public void onStart(List<? extends KtFile> files) {
        Map<String, List<KtNameReferenceExpression>> writes = new HashMap<>();
        var visitor = new DetektVisitor() {
            @Override
            public void visitBinaryExpression(KtBinaryExpression expression) {
                super.visitBinaryExpression(expression);
                if (KtTokens.ALL_ASSIGNMENTS.contains(expression.getOperationToken())) record(expression.getLeft());
            }

            @Override
            public void visitUnaryExpression(KtUnaryExpression expression) {
                super.visitUnaryExpression(expression);
                var operation = expression.getOperationToken();
                if (operation == KtTokens.PLUSPLUS || operation == KtTokens.MINUSMINUS) record(expression.getBaseExpression());
            }

            @Override
            public void visitCallableReferenceExpression(KtCallableReferenceExpression expression) {
                super.visitCallableReferenceExpression(expression);
                // A property reference may be used as a KMutableProperty even when there's no direct assignment.
                record(expression.getCallableReference());
            }

            private void record(KtExpression target) {
                var expression = KtPsiUtil.deparenthesize(target);
                if (expression instanceof KtQualifiedExpression qualified) expression = qualified.getSelectorExpression();
                if (expression instanceof KtNameReferenceExpression reference) {
                    writes.computeIfAbsent(reference.getReferencedName(), ignored -> new ArrayList<>()).add(reference);
                }
            }
        };
        files.forEach(file -> file.accept(visitor));
        files.forEach(file -> file.putUserData(POSSIBLE_WRITES, writes));
    }
}
