package org.rj.modelgen.bpmn.script;

/**
 * Turns a canonical variable read into executable Groovy. The default maps everything to the payload; render
 * preparation substitutes generated node outputs (e.g. {@code reasonCode}) where they are in scope.
 */
@FunctionalInterface
public interface ReadResolver {

    ReadResolver PAYLOAD = path -> "payload." + path;

    String resolve(String path);
}
