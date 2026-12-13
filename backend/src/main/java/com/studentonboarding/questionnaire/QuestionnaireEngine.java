package com.studentonboarding.questionnaire;

import com.studentonboarding.questionnaire.Definition.ContentDef;
import com.studentonboarding.questionnaire.Definition.QuestionDef;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Pure, deterministic rule engine (no I/O, no LLM). Selection = first eligible unanswered question in
 * configured order. Content cards use the same eligibility rules.
 */
public final class QuestionnaireEngine {
    private QuestionnaireEngine() {}

    public static final Set<String> TYPES = Set.of("CHOICE", "NUMBER", "TEXT");
    public static final int MAX_PATHS = 2000;
    private static final String ANY = "<any>";

    public static boolean eligible(String when, Map<String, String> answers) {
        return PredicateParser.parse(when).test(answers);
    }

    public static Optional<QuestionDef> next(Definition def, Map<String, String> answers) {
        return def.ordered().stream()
                .filter(q -> !answers.containsKey(q.id()) && eligible(q.when(), answers))
                .findFirst();
    }

    public static List<ContentDef> visibleContent(Definition def, Map<String, String> answers) {
        return def.contentOrEmpty().stream().filter(c -> eligible(c.when(), answers)).toList();
    }

    /** Validates and normalises a submitted value. @throws IllegalArgumentException with a user-facing message. */
    public static String normalizeAnswer(QuestionDef q, String raw) {
        if (raw == null || raw.isBlank()) throw new IllegalArgumentException("An answer is required");
        String v = raw.trim();
        switch (q.type()) {
            case "CHOICE" -> {
                return q.choices().stream().filter(c -> c.equalsIgnoreCase(v)).findFirst()
                        .orElseThrow(() -> new IllegalArgumentException("Choose one of " + q.choices()));
            }
            case "NUMBER" -> {
                int n;
                try { n = Integer.parseInt(v); } catch (NumberFormatException e) { throw new IllegalArgumentException("Enter a whole number"); }
                if (q.min() != null && n < q.min() || q.max() != null && n > q.max()) {
                    throw new IllegalArgumentException("Enter a number between " + q.min() + " and " + q.max());
                }
                return Integer.toString(n);
            }
            default -> {
                if (v.length() > 500) throw new IllegalArgumentException("Keep it under 500 characters");
                return v;
            }
        }
    }

    /** One complete walk through the questionnaire. */
    public record Path(Map<String, String> answers, List<String> questions, List<String> content) {}

    /**
     * Enumerates every distinct path by branching on each choice of every question that some rule
     * references. Answers no rule reads (free text, numbers, unreferenced choices) cannot change what is
     * asked or shown, so one representative value is used for them.
     */
    public static List<Path> paths(Definition def) {
        Set<String> decisive = new HashSet<>();
        def.questions().forEach(q -> PredicateParser.parse(q.when()).references((id, v) -> decisive.add(id)));
        def.contentOrEmpty().forEach(c -> PredicateParser.parse(c.when()).references((id, v) -> decisive.add(id)));
        List<Path> out = new ArrayList<>();
        walk(def, decisive, new LinkedHashMap<>(), out);
        return out;
    }

    private static void walk(Definition def, Set<String> decisive, LinkedHashMap<String, String> answers, List<Path> out) {
        if (out.size() > MAX_PATHS) return;
        Optional<QuestionDef> q = next(def, answers);
        if (q.isEmpty()) {
            out.add(new Path(new LinkedHashMap<>(answers), new ArrayList<>(answers.keySet()),
                    visibleContent(def, answers).stream().map(ContentDef::id).toList()));
            return;
        }
        List<String> values = "CHOICE".equals(q.get().type()) && decisive.contains(q.get().id()) ? q.get().choices() : List.of(ANY);
        for (String v : values) {
            answers.put(q.get().id(), v);
            walk(def, decisive, answers, out);
            answers.remove(q.get().id());
        }
    }

    /** Publish-time validation. Empty list = publishable. */
    public static List<String> validate(Definition def) {
        List<String> e = new ArrayList<>();
        if (def == null || def.questions() == null || def.questions().isEmpty()) {
            e.add("At least one question is required");
            return e;
        }
        Set<String> ids = new HashSet<>();
        Set<Integer> orders = new HashSet<>();
        Map<String, QuestionDef> byId = new HashMap<>();
        for (QuestionDef q : def.questions()) {
            String id = q.id() == null ? "" : q.id();
            if (!id.matches("[A-Za-z][A-Za-z0-9_]{0,30}")) e.add("Question id '" + id + "' must start with a letter and use letters, digits or _");
            if (!ids.add(id)) e.add("Duplicate id '" + id + "'");
            if (!orders.add(q.order())) e.add(id + ": duplicate display order " + q.order());
            if (q.text() == null || q.text().isBlank() || q.text().length() > 300) e.add(id + ": text is required (max 300 chars)");
            if (!TYPES.contains(q.type())) { e.add(id + ": type must be CHOICE, NUMBER or TEXT"); continue; }
            byId.put(id, q);
            switch (q.type()) {
                case "CHOICE" -> {
                    List<String> ch = q.choices() == null ? List.of() : q.choices();
                    if (ch.size() < 2) e.add(id + ": a CHOICE question needs at least 2 choices");
                    if (new HashSet<>(ch).size() != ch.size()) e.add(id + ": duplicate choices");
                    ch.stream().filter(c -> c == null || !c.matches("[A-Za-z0-9_-]{1,40}"))
                            .forEach(c -> e.add(id + ": choice '" + c + "' must use letters, digits, _ or - (max 40)"));
                }
                case "NUMBER" -> {
                    if (q.min() == null || q.max() == null || q.min() >= q.max()) e.add(id + ": NUMBER needs min < max");
                }
                default -> { }
            }
        }
        if (def.content() != null) {
            for (ContentDef c : def.content()) {
                String id = c.id() == null ? "" : c.id();
                if (!id.matches("[A-Za-z][A-Za-z0-9_]{0,30}")) e.add("Content id '" + id + "' must start with a letter and use letters, digits or _");
                if (!ids.add(id)) e.add("Duplicate id '" + id + "'");
                if (c.title() == null || c.title().isBlank()) e.add(id + ": content title is required");
            }
        }
        // Rule references: must exist, be CHOICE, use valid choices, and point to EARLIER questions (=> no cycles).
        for (QuestionDef q : def.questions()) checkRule(q.id(), q.when(), q.order(), byId, e);
        if (def.content() != null) for (ContentDef c : def.content()) checkRule(c.id(), c.when(), Integer.MAX_VALUE, byId, e);
        if (!e.isEmpty()) return e;

        // Reachability: every question/content must appear on at least one path (catches contradictory rules).
        List<Path> paths = paths(def);
        if (paths.size() > MAX_PATHS) {
            e.add("Too many branches to verify (> " + MAX_PATHS + " paths); simplify the rules");
            return e;
        }
        Set<String> askedSomewhere = new HashSet<>();
        Set<String> shownSomewhere = new HashSet<>();
        paths.forEach(p -> { askedSomewhere.addAll(p.questions()); shownSomewhere.addAll(p.content()); });
        for (QuestionDef q : def.ordered()) {
            if (!askedSomewhere.contains(q.id())) e.add(q.id() + " is unreachable: its rule '" + q.when() + "' can never be true given earlier answers");
        }
        for (ContentDef c : def.contentOrEmpty()) {
            if (!shownSomewhere.contains(c.id())) e.add(c.id() + " is never shown: its rule '" + c.when() + "' can never be true");
        }
        return e;
    }

    private static void checkRule(String ownerId, String when, int ownerOrder, Map<String, QuestionDef> byId, List<String> e) {
        Predicate p;
        try {
            p = PredicateParser.parse(when);
        } catch (PredicateParser.SyntaxException ex) {
            e.add(ownerId + ": rule syntax error - " + ex.getMessage());
            return;
        }
        p.references((qid, value) -> {
            QuestionDef ref = byId.get(qid);
            if (ref == null) { e.add(ownerId + ": rule references unknown question " + qid); return; }
            if (qid.equals(ownerId)) { e.add(ownerId + ": rule cannot reference itself"); return; }
            if (ref.order() >= ownerOrder) { e.add(ownerId + ": rule references " + qid + " which is not asked earlier (dependency order/cycle)"); return; }
            if (!"CHOICE".equals(ref.type())) { e.add(ownerId + ": rules may only reference CHOICE questions (" + qid + " is " + ref.type() + ")"); return; }
            if (!ref.choices().contains(value)) e.add(ownerId + ": '" + value + "' is not a choice of " + qid + " " + ref.choices());
        });
    }
}
