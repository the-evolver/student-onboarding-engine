package com.studentonboarding.admin;

import com.studentonboarding.enrollment.EnrollmentService;
import com.studentonboarding.policy.Policy;
import com.studentonboarding.policy.PolicyService;
import com.studentonboarding.policy.Templates;
import com.studentonboarding.questionnaire.Definition;
import com.studentonboarding.questionnaire.QuestionVersionService;
import com.studentonboarding.questionnaire.QuestionnaireEngine;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/admin")
public class AdminController {
    public record ReasonRequest(String reason) {}
    public record ResendRequest(String reason, boolean overridePause, String requestId) {}
    public record TrialRequest(String programKey) {}
    public record PreviewRequest(Definition definition, Map<String, String> answers) {}

    private final AdminQueryService queries;
    private final AdminControlService controls;
    private final EnrollmentService enrollment;
    private final PolicyService policy;
    private final QuestionVersionService versions;
    private final JdbcClient jdbc;
    private final ProspectService prospects;

    public AdminController(AdminQueryService queries, AdminControlService controls, EnrollmentService enrollment,
                           PolicyService policy, QuestionVersionService versions, JdbcClient jdbc, ProspectService prospects) {
        this.prospects = prospects;
        this.queries = queries;
        this.controls = controls;
        this.enrollment = enrollment;
        this.policy = policy;
        this.versions = versions;
        this.jdbc = jdbc;
    }

    // ---- Pipeline & detail ----
    @GetMapping("/students")
    public Map<String, Object> pipeline(@RequestParam(required = false) String stage, @RequestParam(required = false) Boolean paused,
                                        @RequestParam(required = false) Boolean attention, @RequestParam(required = false) String q,
                                        @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        return queries.pipeline(stage, paused, attention, q, page, size);
    }

    @GetMapping("/students/{id}")
    public Map<String, Object> detail(@PathVariable UUID id) { return queries.detail(id); }

    @GetMapping("/students/{id}/notifications")
    public List<Map<String, Object>> notifications(@PathVariable UUID id) {
        queries.detail(id);  // 404 for unknown student
        return queries.notifications(id, null, null, 500);
    }

    // ---- Controls ----
    @PostMapping("/students/{id}/trial")
    public EnrollmentService.Result trial(@PathVariable UUID id, @RequestHeader("Idempotency-Key") String key,
                                          @RequestBody(required = false) TrialRequest body, Authentication auth) {
        if (key == null || !key.matches("[A-Za-z0-9-]{8,64}")) throw com.studentonboarding.common.ApiException.badRequest("MALFORMED_REQUEST", "Idempotency-Key header (8-64 chars) is required");
        String program = body == null || body.programKey() == null || body.programKey().isBlank() ? EnrollmentService.DEFAULT_PROGRAM : body.programKey();
        return enrollment.grantTrial(id, key, program, auth.getName());
    }

    @PostMapping("/students/{id}/pause")
    public Map<String, Object> pause(@PathVariable UUID id, @RequestBody ReasonRequest r, Authentication auth) {
        controls.pause(id, r.reason(), auth.getName());
        return Map.of("paused", true);
    }

    @PostMapping("/students/{id}/resume")
    public Map<String, Object> resume(@PathVariable UUID id, @RequestBody ReasonRequest r, Authentication auth) {
        controls.resume(id, r.reason(), auth.getName());
        return Map.of("paused", false);
    }

    @PostMapping("/students/{id}/resend")
    public Map<String, Object> resend(@PathVariable UUID id, @RequestBody ResendRequest r, Authentication auth) {
        return controls.resend(id, r.reason(), r.overridePause(), r.requestId(), auth.getName());
    }

    @PostMapping("/students/{id}/reopen-reminders")
    public Map<String, Object> reopen(@PathVariable UUID id, @RequestBody ReasonRequest r, Authentication auth) {
        return controls.reopenReminders(id, r.reason(), auth.getName());
    }

    @PostMapping("/students/{id}/reveal-link")
    public Map<String, Object> reveal(@PathVariable UUID id, Authentication auth) {
        return controls.revealParentLink(id, auth.getName());
    }

    // ---- Attention, outbox, ops, audit ----
    @GetMapping("/attention")
    public List<Map<String, Object>> attention(@RequestParam(required = false) String type, @RequestParam(defaultValue = "true") Boolean open) {
        return queries.attention(null, type, open);
    }

    @PostMapping("/attention/{id}/resolve")
    public Map<String, Object> resolve(@PathVariable UUID id, @RequestBody ReasonRequest r, Authentication auth) {
        controls.resolveAttention(id, r.reason(), auth.getName());
        return Map.of("resolved", true);
    }

    @GetMapping("/notifications")
    public List<Map<String, Object>> allNotifications(@RequestParam(required = false) String status, @RequestParam(required = false) String channel,
                                                      @RequestParam(defaultValue = "200") int limit) {
        return queries.notifications(null, status, channel, limit);
    }

    @GetMapping("/ops")
    public Map<String, Object> ops() { return queries.ops(); }

    @GetMapping("/audit")
    public List<Map<String, Object>> audit(@RequestParam(defaultValue = "200") int limit) { return queries.audit(limit); }

    @PostMapping("/cros")
    public Map<String, Object> createCro(@RequestBody ProspectService.CroRequest body, Authentication auth) {
        return prospects.createCro(body, auth.getName());
    }

    /** Create a PROSPECT (payment or trial then enrolls it). Returns a one-time initial password for the student app. */
    @PostMapping("/students")
    public Map<String, Object> createProspect(@RequestBody ProspectService.ProspectRequest body, Authentication auth) {
        return prospects.createProspect(body, null, auth.getName());
    }

    @GetMapping("/parents")
    public List<Map<String, Object>> parents(@RequestParam(required = false) String q) {
        return jdbc.sql("""
                select p.id, p.name, p.phone, string_agg(s.enrollment_code, ', ' order by s.enrollment_code) students
                from parent p left join student s on s.parent_id = p.id
                where (:q::text is null or p.name ilike '%' || :q || '%' or p.phone like '%' || :q || '%')
                group by p.id, p.name, p.phone order by p.name limit 50""")
                .param("q", q == null || q.isBlank() ? null : q.trim())
                .query((rs, n) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", rs.getObject("id", UUID.class));
                    m.put("name", rs.getString("name"));
                    m.put("phone", rs.getString("phone"));
                    m.put("students", rs.getString("students"));
                    return m;
                }).list();
    }

    @GetMapping("/cros")
    public List<Map<String, Object>> cros() {
        return jdbc.sql("select id, name, phone, email from cro order by name").query((rs, n) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", rs.getObject("id", UUID.class));
            m.put("name", rs.getString("name"));
            m.put("phone", rs.getString("phone"));
            m.put("email", rs.getString("email"));
            return m;
        }).list();
    }

    // ---- Configuration ----
    @GetMapping("/config")
    public Map<String, Object> config() {
        PolicyService.Versioned v = policy.current();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("version", v.version());
        m.put("policy", v.policy());
        m.put("allowedPlaceholders", new java.util.TreeSet<>(Templates.ALLOWED));
        m.put("templateKeys", new java.util.TreeSet<>(Templates.REQUIRED_KEYS));
        return m;
    }

    @PutMapping("/config")
    public Map<String, Object> updateConfig(@RequestBody Policy p, Authentication auth) {
        PolicyService.Versioned v = controls.updatePolicy(p, auth.getName());
        return Map.of("version", v.version(), "policy", v.policy());
    }

    // ---- Questionnaire versions ----
    @GetMapping("/question-versions")
    public Map<String, Object> questionVersions() {
        Map<String, Object> m = new LinkedHashMap<>();
        QuestionVersionService.Version pub = versions.published();
        m.put("published", pub);
        var draft = versions.draft();
        m.put("draft", draft.orElse(null));
        m.put("draftErrors", draft.map(d -> QuestionnaireEngine.validate(d.definition())).orElse(List.of()));
        m.put("history", versions.all().stream().map(v -> Map.of("id", v.id(), "status", v.status(),
                "publishedAt", String.valueOf(v.publishedAt()), "publishedBy", String.valueOf(v.publishedBy()))).toList());
        m.put("sessionsByVersion", jdbc.sql("select version_id, count(*) c from questionnaire_session group by version_id order by version_id")
                .query((rs, n) -> Map.of("versionId", rs.getInt("version_id"), "sessions", rs.getLong("c"))).list());
        return m;
    }

    @PutMapping("/question-versions/draft")
    public Map<String, Object> saveDraft(@RequestBody Definition def, Authentication auth) {
        return versions.saveDraft(def, auth.getName());
    }

    @DeleteMapping("/question-versions/draft")
    public Map<String, Object> discardDraft(Authentication auth) {
        versions.discardDraft(auth.getName());
        return Map.of("discarded", true);
    }

    @PostMapping("/question-versions/publish")
    public QuestionVersionService.Version publish(Authentication auth) {
        return versions.publish(auth.getName());
    }

    /** Validate a definition and enumerate every path (e.g. the YES and NO branches) without saving. */
    @PostMapping("/question-versions/preview")
    public Map<String, Object> preview(@RequestBody PreviewRequest req) {
        Definition def = req.definition() == null ? versions.published().definition() : req.definition();
        Map<String, Object> m = new LinkedHashMap<>();
        List<String> errors = QuestionnaireEngine.validate(def);
        m.put("errors", errors);
        try {
            List<QuestionnaireEngine.Path> paths = new ArrayList<>(QuestionnaireEngine.paths(def));
            m.put("paths", paths.size() > 200 ? paths.subList(0, 200) : paths);
            m.put("pathCount", paths.size());
        } catch (RuntimeException e) {
            m.put("pathCount", 0);   // rule syntax errors are already listed in "errors"
        }
        return m;
    }
}
