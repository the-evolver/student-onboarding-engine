package com.studentonboarding.student;

import com.studentonboarding.lifecycle.StudentRepository;
import com.studentonboarding.lifecycle.StudentRow;
import com.studentonboarding.questionnaire.QuestionnaireService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Student app API. Every call except login is scoped to the authenticated student; no student id is accepted. */
@RestController
@RequestMapping("/api/student")
public class StudentController {
    public record LoginRequest(String loginId, String password) {}
    public record AnswerRequest(String questionId, String value) {}
    public record LogRequest(java.time.LocalDate date) {}

    private final StudentAuthService auth;
    private final QuestionnaireService questionnaire;
    private final StudentRepository students;
    private final com.studentonboarding.engagement.EngagementService engagement;

    public StudentController(StudentAuthService auth, QuestionnaireService questionnaire, StudentRepository students,
                             com.studentonboarding.engagement.EngagementService engagement) {
        this.auth = auth;
        this.questionnaire = questionnaire;
        this.students = students;
        this.engagement = engagement;
    }

    @PostMapping("/login")
    public Map<String, Object> login(@RequestBody LoginRequest req) {
        return auth.login(req.loginId(), req.password());
    }

    @GetMapping("/me")
    public Map<String, Object> me(@AuthenticationPrincipal UUID studentId) {
        StudentRow s = students.get(studentId);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("firstName", s.firstName());
        m.put("stage", s.stage());
        m.put("onboardedAt", s.onboardedAt());
        return m;
    }

    @GetMapping("/questionnaire")
    public Map<String, Object> questionnaire(@AuthenticationPrincipal UUID studentId) {
        return questionnaire.state(studentId);
    }

    @PostMapping("/questionnaire/answers")
    public Map<String, Object> answer(@AuthenticationPrincipal UUID studentId, @RequestBody AnswerRequest req) {
        if (req.questionId() == null) throw com.studentonboarding.common.ApiException.badRequest("MALFORMED_REQUEST", "questionId is required");
        return questionnaire.answer(studentId, req.questionId(), req.value());
    }

    @PostMapping("/logs")
    public Map<String, Object> submitLog(@AuthenticationPrincipal UUID studentId, @RequestBody(required = false) LogRequest req) {
        return engagement.submitLog(studentId, req == null ? null : req.date());
    }

    @GetMapping("/logs")
    public Map<String, Object> logs(@AuthenticationPrincipal UUID studentId) {
        return Map.of("today", engagement.today().toString(), "dates", engagement.recentLogs(studentId));
    }
}
