package com.studentonboarding.questionnaire;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * A questionnaire version. `when` is an eligibility rule in the predicate DSL, e.g.
 *   Q1 = YES
 *   Q4 IN (STUDY, BUSINESS)
 *   Q1 = YES AND (Q2 = JEE OR Q2 = NEET)
 * Blank `when` = always eligible. A rule on an unanswered question is false (never "true by default").
 */
public record Definition(List<QuestionDef> questions, List<ContentDef> content) {

    public record QuestionDef(String id, String text, String type, List<String> choices, Integer min, Integer max,
                              int order, String when) {}

    public record ContentDef(String id, String title, String body, String when) {}

    public List<QuestionDef> ordered() {
        return questions.stream().sorted(Comparator.comparingInt(QuestionDef::order)).toList();
    }

    public Optional<QuestionDef> question(String id) {
        return questions.stream().filter(q -> q.id().equals(id)).findFirst();
    }

    public List<ContentDef> contentOrEmpty() {
        return content == null ? List.of() : content;
    }

    public static Definition defaults() {
        return new Definition(List.of(
                new QuestionDef("Q1", "Are you preparing for a competitive exam?", "CHOICE", List.of("YES", "NO"), null, null, 1, ""),
                new QuestionDef("Q2", "Which exam are you preparing for?", "CHOICE", List.of("JEE", "NEET", "OTHER"), null, null, 2, "Q1 = YES"),
                new QuestionDef("Q3", "How many hours a day do you spend on exam preparation?", "NUMBER", List.of(), 0, 16, 3, "Q1 = YES"),
                new QuestionDef("Q4", "What is your main goal with the program?", "CHOICE", List.of("STUDY", "HEALTH", "BUSINESS"), null, null, 4, ""),
                new QuestionDef("Q5", "Tell us about your business idea.", "TEXT", List.of(), null, null, 5, "Q4 = BUSINESS"),
                new QuestionDef("Q6", "What is your preferred study routine?", "CHOICE", List.of("EARLY_MORNING", "AFTER_SCHOOL", "LATE_EVENING"), null, null, 6, "Q4 = STUDY")),
                List.of(
                        new ContentDef("C_WELCOME", "Welcome aboard!", "Log your study and health activity every day to build your streak.", ""),
                        new ContentDef("C_EXAM_PLAN", "Your exam preparation plan", "We'll build a weekly plan around your exam timeline.", "Q1 = YES"),
                        new ContentDef("C_JEE", "JEE practice track", "Daily physics, chemistry and maths problem sets.", "Q2 = JEE"),
                        new ContentDef("C_NEET", "NEET practice track", "Daily biology, chemistry and physics problem sets.", "Q2 = NEET"),
                        new ContentDef("C_STUDY", "Study habits", "Short guides on focus, revision and routines.", "Q4 = STUDY"),
                        new ContentDef("C_HEALTH", "Health & fitness", "Track sleep, exercise and nutrition with your mentor.", "Q4 = HEALTH"),
                        new ContentDef("C_BUSINESS", "Business builder", "Mentor sessions to turn your idea into a real venture.", "Q4 = BUSINESS")));
    }
}
