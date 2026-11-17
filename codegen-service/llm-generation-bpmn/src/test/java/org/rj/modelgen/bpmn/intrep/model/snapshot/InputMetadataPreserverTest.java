package org.rj.modelgen.bpmn.intrep.model.snapshot;

import org.junit.jupiter.api.Test;
import org.rj.modelgen.bpmn.component.BpmnComponentLibrary;
import org.rj.modelgen.bpmn.intrep.model.ElementNodeInput;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class InputMetadataPreserverTest {
    private static final BpmnComponentLibrary LIBRARY = new BpmnComponentLibrary() {
        @Override
        public Set<String> getInputPreservationProperties(String name) {
            return Set.of("sourceId", "storageType", "sourcePresent");
        }

        @Override
        public List<String> getInputIdentityProperties(String name) {
            return "attribute".equals(name) ? List.of("name") : List.of();
        }
    };

    private static ElementNodeInput object(String name, ElementNodeInput... properties) {
        var input = new ElementNodeInput();
        input.setName(name);
        input.setProperties(List.of(properties));
        return input;
    }

    private static ElementNodeInput value(String name, String value) {
        return ElementNodeInput.createConstant(name, value);
    }

    private static ElementNodeInput rule(String id, String value, String type) {
        return object("rule", value("sourceId", id), value("value", value), value("storageType", type));
    }

    private static void restore(List<ElementNodeInput> source, List<ElementNodeInput> edited) {
        InputMetadataPreserver.restore(source, edited, LIBRARY, "sourceId");
    }

    @Test
    void changingALeafToAnObjectDoesNotInheritUnrelatedSourceMetadata() {
        var nested = rule("copied", "nested edit", "copied storage type");
        var edited = object("rule", value("value", "intentional edit"),
                value("storageType", "copied storage type"), nested);
        restore(List.of(value("rule", "old shorthand")), List.of(edited));

        assertEquals("intentional edit", edited.findPropertyValueOrDefault("value", null));
        assertNull(edited.findPropertyValueOrDefault("storageType", null));
        assertEquals("nested edit", nested.findPropertyValueOrDefault("value", null));
        assertNull(nested.findPropertyValueOrDefault("sourceId", null));
        assertNull(nested.findPropertyValueOrDefault("storageType", null));
    }

    @Test
    void multipleMetadataFreeSourceEntriesCannotAuthorizeEchoedMetadata() {
        var edited = object("rule", value("value", "intentional edit"), value("storageType", "untrusted"));
        restore(List.of(value("rule", "first"), value("rule", "second")), List.of(edited));
        assertEquals("intentional edit", edited.findPropertyValueOrDefault("value", null));
        assertNull(edited.findPropertyValueOrDefault("storageType", null));
    }

    @Test
    void ambiguousParentsCannotHideSourceIdentityInNestedProperties() {
        var first = object("group", rule("r1", "first", "first storage type"));
        var second = object("group", rule("r2", "second", "second storage type"));
        var edited = object("group", object("rule", value("value", "changed")));
        assertThrows(IllegalStateException.class, () -> restore(List.of(first, second), List.of(edited)));
    }

    @Test
    void explicitIdentitiesAreReservedBeforeAnonymousMatchesRegardlessOfOrder() {
        for (boolean anonymousFirst : List.of(true, false)) {
            var anonymous = object("rule", value("value", "one"));
            var identified = object("rule", value("sourceId", "r1"), value("value", "updated one"));
            restore(List.of(rule("r1", "one", "ATTRIBUTE"), rule("r2", "two", "EXTDATA")),
                    anonymousFirst ? List.of(anonymous, identified) : List.of(identified, anonymous));
            assertEquals("r1", identified.findPropertyValueOrDefault("sourceId", null));
            assertEquals("r2", anonymous.findPropertyValueOrDefault("sourceId", null));
            assertEquals("EXTDATA", anonymous.findPropertyValueOrDefault("storageType", null));
        }
    }

    @Test
    void explicitNewIdsDoNotMatchSourcesWhichHadNoId() {
        var source = object("rule", value("value", "old"), value("storageType", "ATTRIBUTE"));
        var edited = object("rule", value("sourceId", "new"), value("value", "new"));
        restore(List.of(source), List.of(edited));
        assertEquals("new", edited.findPropertyValueOrDefault("sourceId", null));
        assertNull(edited.findPropertyValueOrDefault("storageType", null));
    }

    @Test
    void restoresSourceOnlyPropertiesWithoutOverwritingAnEdit() {
        var source = rule("r1", "before", "ATTRIBUTE");
        var edited = object("rule", value("value", "after"), value("storageType", "wrong"));
        restore(List.of(source), List.of(edited));
        assertEquals("r1", edited.findPropertyValueOrDefault("sourceId", null));
        assertEquals("ATTRIBUTE", edited.findPropertyValueOrDefault("storageType", null));
        assertEquals("after", edited.findPropertyValueOrDefault("value", null));
        assertEquals("before", source.findPropertyValueOrDefault("value", null));
    }

    @Test
    void matchesRepeatedEntriesAcrossReorderingAndAnEdit() {
        var source = List.of(rule("r1", "one", "ATTRIBUTE"), rule("r2", "two", "EXTDATA"));
        var changed = object("rule", value("value", "edited"));
        var untouched = object("rule", value("value", "one"));
        restore(source, List.of(changed, untouched));
        assertEquals("r2", changed.findPropertyValueOrDefault("sourceId", null));
        assertEquals("EXTDATA", changed.findPropertyValueOrDefault("storageType", null));
        assertEquals("r1", untouched.findPropertyValueOrDefault("sourceId", null));
    }

    @Test
    void explicitIdsDisambiguateSimultaneouslyChangedRepeatedEntries() {
        var first = object("rule", value("sourceId", "r2"), value("value", "changed two"));
        var second = object("rule", value("sourceId", "r1"), value("value", "changed one"));
        restore(List.of(rule("r1", "one", "ATTRIBUTE"), rule("r2", "two", "EXTDATA")), List.of(first, second));
        assertEquals("EXTDATA", first.findPropertyValueOrDefault("storageType", null));
        assertEquals("ATTRIBUTE", second.findPropertyValueOrDefault("storageType", null));
    }

    @Test
    void doesNotGuessWhenBothRepeatedEntriesLoseIdsAndChange() {
        var edited = List.of(object("rule", value("value", "changed one")), object("rule", value("value", "changed two")));
        var error = assertThrows(IllegalStateException.class, () -> restore(
                List.of(rule("r1", "one", "ATTRIBUTE"), rule("r2", "two", "EXTDATA")), edited));
        assertTrue(error.getMessage().contains("ambiguous repeated input 'rule'"));
    }

    @Test
    void deletedAndNewEntriesAreNotReplacedWithOriginalEntries() {
        var kept = object("rule", value("sourceId", "r2"), value("value", "two"));
        var added = object("rule", value("sourceId", "r3"), value("value", "new"));
        var edited = List.of(kept, added);
        restore(List.of(rule("r1", "one", "ATTRIBUTE"), rule("r2", "two", "EXTDATA")), edited);
        assertEquals(2, edited.size());
        assertEquals("EXTDATA", kept.findPropertyValueOrDefault("storageType", null));
        assertNull(added.findPropertyValueOrDefault("storageType", null));
        assertEquals("r3", added.findPropertyValueOrDefault("sourceId", null));
    }

    @Test
    void semanticKeysMatchNestedAttributesWithoutRestoringDeletedValues() {
        var source = object("rule", value("sourceId", "r1"),
                object("attribute", value("name", "region"), value("value", "EMEA"), value("storageType", "ATTRIBUTE")),
                object("attribute", value("name", "roles"), value("value", "OPS"), value("storageType", "EXTDATA")));
        var attribute = object("attribute", value("name", "roles"), value("value", "REVIEW"));
        var edited = object("rule", attribute);
        restore(List.of(source), List.of(edited));
        assertEquals("EXTDATA", attribute.findPropertyValueOrDefault("storageType", null));
        assertEquals("REVIEW", attribute.findPropertyValueOrDefault("value", null));
        assertEquals(1, edited.findAllProperties("attribute").size());
    }

    @Test
    void anAddedUnidentifiedEntryDoesNotInheritTheKeptEntrysMetadata() {
        var kept = object("rule", value("value", "one"));
        var added = object("rule", value("value", "new"));
        restore(List.of(rule("r1", "one", "ATTRIBUTE")), List.of(added, kept));
        assertEquals("r1", kept.findPropertyValueOrDefault("sourceId", null));
        assertNull(added.findPropertyValueOrDefault("sourceId", null));
        assertNull(added.findPropertyValueOrDefault("storageType", null));
    }

    @Test
    void duplicatedSourceIdsAreRejectedInsteadOfBeingReused() {
        var first = object("rule", value("sourceId", "r1"), value("value", "one"));
        var clone = object("rule", value("sourceId", "r1"), value("value", "new"));
        assertThrows(IllegalStateException.class, () -> restore(List.of(rule("r1", "one", "ATTRIBUTE")), List.of(first, clone)));
    }

    @Test
    void newEntriesCannotCopySourceOnlyConfigurationFromAnotherInstance() {
        var added = object("rule", value("sourceId", "r3"), value("value", "new"),
                value("storageType", "EXTDATA"), value("sourcePresent", "true"));
        restore(List.of(rule("r1", "one", "ATTRIBUTE")), List.of(added));
        assertEquals("r3", added.findPropertyValueOrDefault("sourceId", null));
        assertNull(added.findPropertyValueOrDefault("storageType", null));
        assertNull(added.findPropertyValueOrDefault("sourcePresent", null));
    }

    @Test
    void duplicateNaturalKeysUseDistinctSemanticsInsteadOfArbitraryOwnership() {
        var source = List.of(object("attribute", value("name", "region"), value("value", "one"), value("sourceId", "a1")),
                object("attribute", value("name", "region"), value("value", "two"), value("sourceId", "a2")));
        var second = object("attribute", value("name", "region"), value("value", "two"));
        var first = object("attribute", value("name", "region"), value("value", "one"));
        restore(source, List.of(second, first));
        assertEquals("a2", second.findPropertyValueOrDefault("sourceId", null));
        assertEquals("a1", first.findPropertyValueOrDefault("sourceId", null));
        assertThrows(IllegalStateException.class, () -> restore(source, List.of(
                object("attribute", value("name", "region"), value("value", "changed one")),
                object("attribute", value("name", "region"), value("value", "changed two")))));
    }

    @Test
    void clonedNewNodesDiscardNestedSourceIdentitiesAndKeepSemanticValues() {
        var attribute = object("attribute", value("sourceId", "a1"), value("name", "region"), value("value", "EMEA"));
        var clone = object("rule", value("sourceId", "r1"), value("storageType", "ATTRIBUTE"), attribute);
        InputMetadataPreserver.discard(List.of(clone), LIBRARY);
        assertNull(clone.findPropertyValueOrDefault("sourceId", null));
        assertNull(attribute.findPropertyValueOrDefault("sourceId", null));
        assertEquals("EMEA", attribute.findPropertyValueOrDefault("value", null));
    }

    @Test
    void emptySourceIdsAreTreatedAsOmittedIds() {
        var edited = object("rule", value("sourceId", ""), value("value", "after"));
        restore(List.of(rule("r1", "before", "ATTRIBUTE")), List.of(edited));
        assertEquals("r1", edited.findPropertyValueOrDefault("sourceId", null));
        assertEquals("ATTRIBUTE", edited.findPropertyValueOrDefault("storageType", null));
    }

    @Test
    void metadataAbsentInSourceIsNotAcceptedAsNewSourceConfiguration() {
        var source = object("rule", value("sourceId", "r1"), value("value", "before"));
        var edited = object("rule", value("value", "after"), value("sourcePresent", "true"));
        restore(List.of(source), List.of(edited));
        assertTrue(edited.findProperty("sourcePresent").isEmpty());
    }
}
