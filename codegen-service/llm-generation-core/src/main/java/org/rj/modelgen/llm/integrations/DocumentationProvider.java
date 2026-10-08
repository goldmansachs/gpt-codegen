package org.rj.modelgen.llm.integrations;

import reactor.core.publisher.Mono;

public interface DocumentationProvider {
    Mono<String> retrieveContext(String query);
}
