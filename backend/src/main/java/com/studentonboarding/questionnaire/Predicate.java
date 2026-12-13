package com.studentonboarding.questionnaire;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;

/** Typed rule AST: equality, membership, AND, OR over earlier answers. No scripts, no evaluation of code. */
public sealed interface Predicate {

    /** Missing answer => false. */
    boolean test(Map<String, String> answers);

    /** Visit every (questionId, value) the rule references (for validation). */
    void references(BiConsumer<String, String> visitor);

    record Eq(String questionId, String value) implements Predicate {
        public boolean test(Map<String, String> a) { return value.equals(a.get(questionId)); }
        public void references(BiConsumer<String, String> v) { v.accept(questionId, value); }
        public String toString() { return questionId + " = " + value; }
    }

    record In(String questionId, Set<String> values) implements Predicate {
        public boolean test(Map<String, String> a) { return a.containsKey(questionId) && values.contains(a.get(questionId)); }
        public void references(BiConsumer<String, String> v) { values.forEach(x -> v.accept(questionId, x)); }
        public String toString() { return questionId + " IN (" + String.join(", ", values) + ")"; }
    }

    record And(List<Predicate> parts) implements Predicate {
        public boolean test(Map<String, String> a) { return parts.stream().allMatch(p -> p.test(a)); }
        public void references(BiConsumer<String, String> v) { parts.forEach(p -> p.references(v)); }
    }

    record Or(List<Predicate> parts) implements Predicate {
        public boolean test(Map<String, String> a) { return parts.stream().anyMatch(p -> p.test(a)); }
        public void references(BiConsumer<String, String> v) { parts.forEach(p -> p.references(v)); }
    }

    record Always() implements Predicate {
        public boolean test(Map<String, String> a) { return true; }
        public void references(BiConsumer<String, String> v) { }
    }

    Predicate ALWAYS = new Always();
}
