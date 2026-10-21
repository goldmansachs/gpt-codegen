package org.rj.modelgen.llm.integrations;

import reactor.core.publisher.Mono;

import java.util.List;

public interface DocumentationProvider {
    Mono<String> retrieveContext(String query, List<String> sources);
}
