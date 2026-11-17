package org.rj.modelgen.bpmn.script;

import org.codehaus.groovy.ast.ModuleNode;
import org.codehaus.groovy.control.CompilationUnit;
import org.codehaus.groovy.control.CompilerConfiguration;
import org.codehaus.groovy.control.Phases;
import org.codehaus.groovy.control.SourceUnit;

import java.util.Set;

/** The one place script text from an LLM or a user's BPMN is compiled, so no caller can resolve dependencies by accident. */
public final class SafeGroovyCompiler {

    // Grab downloads and loads dependencies during CONVERSION, whatever way the annotation is spelled or imported.
    private static final Set<String> DISABLED_TRANSFORMATIONS = Set.of("groovy.grape.GrabAnnotationTransformation");

    private SafeGroovyCompiler() {
    }

    public static CompilerConfiguration configuration() {
        CompilerConfiguration configuration = new CompilerConfiguration();
        configuration.setDisabledGlobalASTTransformations(DISABLED_TRANSFORMATIONS);
        return configuration;
    }

    public static ModuleNode parse(String text) {
        CompilationUnit unit = new CompilationUnit(configuration());
        SourceUnit source = unit.addSource("Script" + Integer.toHexString(text.hashCode() & 0xffffff) + ".groovy", text);
        unit.compile(Phases.CONVERSION);
        return source.getAST();
    }
}
