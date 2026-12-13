package com.studentonboarding;

import com.studentonboarding.questionnaire.Definition;
import com.studentonboarding.questionnaire.Definition.ContentDef;
import com.studentonboarding.questionnaire.Definition.QuestionDef;
import com.studentonboarding.questionnaire.PredicateParser;
import com.studentonboarding.questionnaire.QuestionnaireEngine;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class QuestionnaireEngineTest {

    @Test
    void parserHandlesEqualityMembershipAndOr() {
        var p = PredicateParser.parse("Q1 = YES and (Q4 in (STUDY, BUSINESS) or Q2 = JEE)");
        assertThat(p.test(Map.of("Q1", "YES", "Q4", "STUDY"))).isTrue();
        assertThat(p.test(Map.of("Q1", "YES", "Q2", "JEE"))).isTrue();
        assertThat(p.test(Map.of("Q1", "NO", "Q4", "STUDY"))).isFalse();
    }

    @Test
    void missingAnswerIsNotTrue() {
        assertThat(PredicateParser.parse("Q1 = YES").test(Map.of())).isFalse();
        assertThat(PredicateParser.parse("Q1 IN (YES)").test(Map.of())).isFalse();
    }

    @Test
    void syntaxErrorsAreReported() {
        assertThatThrownBy(() -> PredicateParser.parse("Q1 = ")).isInstanceOf(PredicateParser.SyntaxException.class);
        assertThatThrownBy(() -> PredicateParser.parse("Q1 == YES")).isInstanceOf(PredicateParser.SyntaxException.class);
        assertThatThrownBy(() -> PredicateParser.parse("Q1 = YES AND")).isInstanceOf(PredicateParser.SyntaxException.class);
    }

    @Test
    void defaultDefinitionIsValidAndHasExpectedPaths() {
        Definition d = Definition.defaults();
        assertThat(QuestionnaireEngine.validate(d)).isEmpty();
        // Q1 (2) -> YES branch: Q2 (3) x Q4 (3) ; NO branch: Q4 (3)  => 9 + 3 = 12 paths
        assertThat(QuestionnaireEngine.paths(d)).hasSize(12);
    }

    @Test
    void noPathNeverAsksExamQuestionsOrShowsExamContent() {
        Definition d = Definition.defaults();
        var noPaths = QuestionnaireEngine.paths(d).stream().filter(p -> "NO".equals(p.answers().get("Q1"))).toList();
        assertThat(noPaths).isNotEmpty().allSatisfy(p -> {
            assertThat(p.questions()).doesNotContain("Q2", "Q3");
            assertThat(p.content()).doesNotContain("C_EXAM_PLAN", "C_JEE", "C_NEET");
        });
    }

    @Test
    void validationCatchesBadReferencesCyclesAndContradictions() {
        List<QuestionDef> qs = new ArrayList<>(Definition.defaults().questions());
        qs.add(new QuestionDef("Q7", "Forward ref", "CHOICE", List.of("A", "B"), null, null, 7, "Q8 = A"));
        qs.add(new QuestionDef("Q8", "Contradiction", "CHOICE", List.of("A", "B"), null, null, 8, "Q1 = YES AND Q1 = NO"));
        qs.add(new QuestionDef("Q9", "Bad value", "CHOICE", List.of("A", "B"), null, null, 9, "Q1 = MAYBE"));
        qs.add(new QuestionDef("Q10", "Number ref", "TEXT", List.of(), null, null, 10, "Q3 = 5"));
        qs.add(new QuestionDef("Q2", "Duplicate id", "CHOICE", List.of("A", "B"), null, null, 11, ""));
        var errors = QuestionnaireEngine.validate(new Definition(qs, Definition.defaults().content()));
        assertThat(String.join("\n", errors))
                .contains("Q7: rule references Q8 which is not asked earlier")
                .contains("Q9: 'MAYBE' is not a choice of Q1")
                .contains("Q10: rules may only reference CHOICE questions")
                .contains("Duplicate id 'Q2'");

        List<QuestionDef> contradictory = new ArrayList<>(Definition.defaults().questions());
        contradictory.add(new QuestionDef("Q8", "Contradiction", "CHOICE", List.of("A", "B"), null, null, 8, "Q1 = YES AND Q1 = NO"));
        var errors2 = QuestionnaireEngine.validate(new Definition(contradictory, List.of(new ContentDef("C1", "t", "b", "Q8 = A"))));
        assertThat(errors2).anyMatch(e -> e.startsWith("Q8 is unreachable")).anyMatch(e -> e.startsWith("C1 is never shown"));
    }

    @Test
    void answerNormalisation() {
        QuestionDef hours = Definition.defaults().questions().get(2);
        assertThat(QuestionnaireEngine.normalizeAnswer(hours, " 4 ")).isEqualTo("4");
        assertThatThrownBy(() -> QuestionnaireEngine.normalizeAnswer(hours, "30")).hasMessageContaining("between 0 and 16");
        QuestionDef q1 = Definition.defaults().questions().get(0);
        assertThat(QuestionnaireEngine.normalizeAnswer(q1, "yes")).isEqualTo("YES");
    }
}
