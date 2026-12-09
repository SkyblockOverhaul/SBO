package net.sbo.mod.processor

import com.google.devtools.ksp.getDeclaredFunctions
import com.google.devtools.ksp.isPrivate
import com.google.devtools.ksp.processing.*
import com.google.devtools.ksp.symbol.*
import java.io.OutputStreamWriter

private const val SBO_EVENT_ANNOTATION =
    "net.sbo.mod.utils.events.annotations.SboEvent"

private const val SBO_MODULE_ANNOTATION =
    "net.sbo.mod.utils.events.annotations.SboModule"

private fun KSClassDeclaration.getClassHierarchy(): List<KSClassDeclaration> {
    val hierarchy = mutableListOf<KSClassDeclaration>()
    var current: KSClassDeclaration? = this

    while (current != null) {
        hierarchy.add(current)
        current = current.parentDeclaration as? KSClassDeclaration
    }

    return hierarchy.asReversed()
}

class SboEventProcessor(
    private val codeGenerator: CodeGenerator,
    private val logger: KSPLogger
) : SymbolProcessor {

    private val generatedOwners = mutableSetOf<String>()
    private val generatedModules = mutableSetOf<String>()

    override fun process(resolver: Resolver): List<KSAnnotated> {
        resolver.getSymbolsWithAnnotation(SBO_MODULE_ANNOTATION)
            .filterIsInstance<KSClassDeclaration>()
            .forEach(::writeModule)

        val symbols = resolver.getSymbolsWithAnnotation(SBO_EVENT_ANNOTATION)

        val classSymbols = symbols.filterIsInstance<KSFunctionDeclaration>()
            .groupBy { it.parentDeclaration as? KSClassDeclaration }

        val deferredSymbols = mutableListOf<KSAnnotated>()

        classSymbols.forEach { (clazz, functions) ->
            if (clazz == null) {
                functions.forEach {
                    logger.error("@SboEvent can only be used inside objects", it)
                }
                return@forEach
            }

            if (clazz.classKind != ClassKind.OBJECT) {
                logger.error(
                    "@SboEvent can only be used inside objects: ${clazz.simpleName.asString()}",
                    clazz
                )
                return@forEach
            }

            val packageName = clazz.packageName.asString()
            val hierarchy = clazz.getClassHierarchy()

            val generatedClassName = "SboEvent_" + hierarchy.joinToString("_") {
                val name = it.simpleName.asString()
                "${name.length}_$name"
            }

            // Keep the former registrar sort order for listeners with equal priority.
            val ownerName = "$packageName.${generatedClassName}_SboEventRegister"
            if (ownerName in generatedOwners) return@forEach

            val instanceRef = clazz.qualifiedName?.asString()
            if (instanceRef == null) {
                logger.error("Cannot resolve listener owner $ownerName", clazz)
                return@forEach
            }

            val listeners = mutableListOf<String>()
            var hasInvalidFunctions = false
            var hasUnresolvedTypes = false

            functions.forEach { fn ->
                if (fn.parameters.size != 1) {
                    logger.error(
                        "@SboEvent functions must have exactly one parameter",
                        fn
                    )
                    hasInvalidFunctions = true
                    return@forEach
                }

                val paramType = fn.parameters.single().type.resolve()

                if (paramType.isError) {
                    hasUnresolvedTypes = true
                    return@forEach
                }

                var declaration = paramType.declaration
                while (declaration is KSTypeAlias) {
                    declaration = declaration.type.resolve().declaration
                }
                val qualifiedName = declaration.qualifiedName?.asString()

                if (qualifiedName == null) {
                    logger.error(
                        "Cannot resolve type for ${fn.simpleName.asString()}",
                        fn
                    )
                    hasInvalidFunctions = true
                    return@forEach
                }

                val priority = fn.annotations.firstOrNull {
                    it.shortName.asString() == "SboEvent" &&
                        it.annotationType.resolve().declaration.qualifiedName?.asString() ==
                            SBO_EVENT_ANNOTATION
                }?.arguments?.find {
                    it.name?.getShortName() == "priority"
                }?.value?.toString()?.toIntOrNull() ?: 1

                val typeParameterCount = (declaration as? KSClassDeclaration)?.typeParameters?.size ?: 0
                val castType = if (typeParameterCount == 0) {
                    qualifiedName
                } else {
                    List(typeParameterCount) { "*" }.joinToString(", ", "$qualifiedName<", ">")
                }
                val function = "$instanceRef.${fn.simpleName.asString()}"
                listeners.add("$qualifiedName\t$castType\t$priority\t$function")
            }

            if (hasUnresolvedTypes) {
                deferredSymbols.addAll(functions)
                return@forEach
            }

            if (hasInvalidFunctions) return@forEach

            val dependencies = functions.mapNotNullTo(mutableSetOf()) {
                it.containingFile
            }.toTypedArray()

            if (dependencies.isEmpty()) {
                logger.error("Cannot determine source dependencies for $ownerName", clazz)
                return@forEach
            }

            val metadataPath = "sbo-event-listeners/${ownerName.replace('.', '/')}"
            val file = codeGenerator.createNewFileByPath(
                Dependencies(aggregating = false, sources = dependencies),
                metadataPath,
                "tsv"
            )
            OutputStreamWriter(file, Charsets.UTF_8).use { writer ->
                writer.write(listeners.joinToString("\n", postfix = "\n"))
            }
            generatedOwners.add(ownerName)
        }

        return deferredSymbols
    }

    /**
     * Writes the name of a @SboModule object to sbo-modules/.
     * The registry task turns these names into SboModules.initAll().
     * Fails the build when the class is no object or has no fun init() that is not private.
     */
    private fun writeModule(clazz: KSClassDeclaration) {
        val name = clazz.qualifiedName?.asString()
            ?: return logger.error("Cannot resolve the name of this @SboModule", clazz)
        if (name in generatedModules) return
        if (clazz.classKind != ClassKind.OBJECT) {
            return logger.error("@SboModule can only be used on objects: $name", clazz)
        }
        val init = clazz.getDeclaredFunctions().firstOrNull {
            it.simpleName.asString() == "init" && it.parameters.isEmpty()
        }
        if (init == null || init.isPrivate()) {
            return logger.error("@SboModule $name needs a fun init() without parameters that is not private", clazz)
        }
        val source = clazz.containingFile
            ?: return logger.error("Cannot determine the source file of $name", clazz)

        val file = codeGenerator.createNewFileByPath(
            Dependencies(aggregating = false, source),
            "sbo-modules/${name.replace('.', '/')}",
            "txt"
        )
        OutputStreamWriter(file, Charsets.UTF_8).use { it.write(name) }
        generatedModules.add(name)
    }
}
