package com.studentonboarding.admin;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.studentonboarding.common.ApiException;
import com.studentonboarding.common.AppClock;
import com.studentonboarding.common.Db;
import com.studentonboarding.lifecycle.Stage;
import com.studentonboarding.lifecycle.StudentRepository;
import com.studentonboarding.lifecycle.StudentRow;
import com.studentonboarding.questionnaire.Definition;
import com.studentonboarding.questionnaire.QuestionVersionService;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Read models for admin screens. Plain SQL, paginated; never returns token material. */
@Service
public class AdminQueryService {
    private final JdbcClient jdbc;
    private final AppClock clock;
    private final StudentRepository students;
    private final QuestionVersionService versions;
    private final ObjectMapper json;

    public AdminQueryService(JdbcClient jdbc, AppClock clock, StudentRepository students,
                             QuestionVersionService versions, ObjectMapper json) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.students = students;
        this.versions = versions;
        this.json = json;
    }

    public Map<String, Object> pipeline(String stage, Boolean paused, Boolean attention, String q, int page, int size) {
        if (size < 1 || size > 200) throw ApiException.badRequest("MALFORMED_REQUEST", "size must be 1-200");
        if (page < 0) throw ApiException.badRequest("MALFORMED_REQUEST", "page must be >= 0");
        StringBuilder where = new StringBuilder(" where 1=1");
        Map<String, Object> params = new HashMap<>();
        if (stage != null && !stage.isBlank()) {
            try { Stage.valueOf(stage); } catch (IllegalArgumentException e) { throw ApiException.badRequest("MALFORMED_REQUEST", "Unknown stage"); }
            where.append(" and s.stage = :stage");
            params.put("stage", stage);
        }
        if (paused != null) where.append(paused ? " and s.paused_at is not null" : " and s.paused_at is null");
        if (attention != null) {
            where.append(attention ? " and exists" : " and not exists")
                 .append(" (select 1 from attention_item a where a.student_id = s.id and a.resolved_at is null)");
        }
        if (q != null && !q.isBlank()) {
            where.append(" and (s.name ilike :q or s.enrollment_code ilike :q or c.name ilike :q)");
            params.put("q", "%" + q.trim() + "%");
        }
        long total = jdbc.sql("select count(*) from student s join cro c on c.id = s.cro_id" + where).params(params).query(Long.class).single();
        params.put("limit", size);
        params.put("offset", page * size);
        Instant now = clock.now();
        List<Map<String, Object>> rows = jdbc.sql("""
                select s.id, s.enrollment_code, s.name, s.stage, s.stage_entered_at, s.paused_at, c.name as cro_name,
                  (select count(*) from scheduled_job j where j.student_id = s.id and j.stage = s.stage and j.kind = 'ROUND'
                       and j.round > 0 and j.status = 'DONE') as reminder_count,
                  nj.kind as next_kind, nj.round as next_round, nj.due_at as next_due,
                  (select count(*) from attention_item a where a.student_id = s.id and a.resolved_at is null) as open_attention,
                  greatest(s.stage_entered_at, (select max(n.created_at) from notification n where n.student_id = s.id),
                           (select max(e.occurred_at) from activity_event e where e.student_id = s.id)) as last_activity
                from student s join cro c on c.id = s.cro_id
                left join lateral (select kind, round, due_at from scheduled_job j where j.student_id = s.id
                    and j.status in ('PENDING','RUNNING') order by due_at limit 1) nj on true
                """ + where + " order by s.enrollment_code limit :limit offset :offset")
                .params(params).query((rs, n) -> pipelineRow(rs, now)).list();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("total", total);
        m.put("page", page);
        m.put("size", size);
        m.put("now", now);
        m.put("items", rows);
        return m;
    }

    private Map<String, Object> pipelineRow(ResultSet rs, Instant now) throws SQLException {
        Map<String, Object> r = new LinkedHashMap<>();
        Stage stage = Stage.valueOf(rs.getString("stage"));
        Instant entered = Db.inst(rs, "stage_entered_at");
        boolean paused = rs.getObject("paused_at") != null;
        r.put("id", rs.getObject("id", UUID.class));
        r.put("enrollmentCode", rs.getString("enrollment_code"));
        r.put("name", rs.getString("name"));
        r.put("stage", stage);
        r.put("stageLabel", stage.label);
        r.put("stageEnteredAt", entered);
        r.put("stageAgeMinutes", entered == null ? null : Duration.between(entered, now).toMinutes());
        r.put("paused", paused);
        r.put("croName", rs.getString("cro_name"));
        r.put("reminderCount", rs.getInt("reminder_count"));
        r.put("openAttention", rs.getInt("open_attention"));
        r.put("lastActivity", Db.inst(rs, "last_activity"));
        String kind = rs.getString("next_kind");
        Instant due = Db.inst(rs, "next_due");
        r.put("nextDueAt", due);
        r.put("nextAction", nextAction(stage, paused, kind, rs.getInt("next_round")));
        return r;
    }

    static String nextAction(Stage stage, boolean paused, String kind, int round) {
        if (paused) return "Paused - no automatic messages";
        if (kind != null) {
            return switch (kind) {
                case "ROUND" -> round == 0 ? "Send initial " + (stage == Stage.WAITING_PARENT_FORM ? "form invitation" : "APK invitation")
                                           : "Send reminder round " + round;
                case "ESCALATION" -> "Escalate to CRO";
                case "LOG_CHECK" -> "Daily study-log check";
                default -> kind;
            };
        }
        return switch (stage) {
            case PROSPECT -> "Awaiting payment or trial";
            case WAITING_PARENT_FORM, WAITING_FIRST_LOGIN -> "Escalated - CRO follow-up";
            case QUESTIONNAIRE -> "Student answering questionnaire";
            case ACTIVE -> "Active";
        };
    }

    public Map<String, Object> detail(UUID id) {
        StudentRow s = students.get(id);
        Instant now = clock.now();
        Map<String, Object> m = new LinkedHashMap<>();
        Map<String, Object> st = new LinkedHashMap<>();
        st.put("id", s.id());
        st.put("enrollmentCode", s.enrollmentCode());
        st.put("name", s.name());
        st.put("stage", s.stage());
        st.put("stageLabel", s.stage().label);
        st.put("stageEnteredAt", s.stageEnteredAt());
        st.put("stageAgeMinutes", s.stageEnteredAt() == null ? null : Duration.between(s.stageEnteredAt(), now).toMinutes());
        st.put("pausedAt", s.pausedAt());
        st.put("firstLoginAt", s.firstLoginAt());
        st.put("onboardedAt", s.onboardedAt());
        st.put("studentPhone", s.studentPhone());
        st.put("loginId", s.loginId());
        m.put("student", st);
        m.put("now", now);
        m.put("contacts", students.contacts(id));
        m.put("enrollment", jdbc.sql("select id, program_key, source, source_reference, payment_reference, paid_at, created_at from enrollment where student_id = :s")
                .param("s", id).query((rs, n) -> row(rs)).optional().orElse(null));
        m.put("history", jdbc.sql("select previous_stage, new_stage, reason, occurred_at from stage_history where student_id = :s order by id")
                .param("s", id).query((rs, n) -> row(rs)).list());
        m.put("form", jdbc.sql("select submitted_at, payload->>'studentPhone' <> '' as student_phone_provided from parent_submission where student_id = :s")
                .param("s", id).query((rs, n) -> row(rs)).optional().orElse(null));
        m.put("tokens", jdbc.sql("""
                select created_at, expires_at, consumed_at, revoked_at,
                  case when consumed_at is not null then 'CONSUMED' when revoked_at is not null then 'REVOKED'
                       when expires_at <= :now then 'EXPIRED' else 'LIVE' end as status
                from onboarding_token where student_id = :s order by created_at""")
                .param("s", id).param("now", Db.ts(now)).query((rs, n) -> row(rs)).list());
        m.put("activity", jdbc.sql("select type, occurred_at from activity_event where student_id = :s order by id desc limit 50")
                .param("s", id).query((rs, n) -> row(rs)).list());
        m.put("questionnaire", questionnaire(id));
        m.put("jobs", jdbc.sql("""
                select id, stage, kind, round, nominal_due_at, due_at, status, attempts, last_error, outcome, anchor_at, policy_version, updated_at
                from scheduled_job where student_id = :s order by created_at""").param("s", id).query((rs, n) -> row(rs)).list());
        m.put("attention", attention(id, null, null));
        m.put("audit", jdbc.sql("select actor, action, reason, details::text as details, occurred_at from audit_log where target = :t order by id desc")
                .param("t", id.toString()).query((rs, n) -> row(rs)).list());
        m.put("studyLogs", jdbc.sql("select log_date, submitted_at from study_log where student_id = :s order by log_date desc limit 14")
                .param("s", id).query((rs, n) -> row(rs)).list());
        boolean waiting = s.stage().isWaiting();
        Map<String, Object> actions = new LinkedHashMap<>();
        actions.put("canGrantTrial", s.stage() == Stage.PROSPECT);
        actions.put("canPause", !s.paused() && s.stage() != Stage.PROSPECT);
        actions.put("canResume", s.paused());
        actions.put("canResend", waiting);
        actions.put("canReopenReminders", waiting && !hasPendingRoundOrEscalation(id, s.stage()));
        actions.put("canRevealLink", clock.isDemo() && s.stage() == Stage.WAITING_PARENT_FORM);
        m.put("actions", actions);
        return m;
    }

    private boolean hasPendingRoundOrEscalation(UUID id, Stage stage) {
        return jdbc.sql("select count(*) from scheduled_job where student_id = :s and stage = :st and status in ('PENDING','RUNNING') and kind in ('ROUND','ESCALATION')")
                .param("s", id).param("st", stage.name()).query(Integer.class).single() > 0;
    }

    private Map<String, Object> questionnaire(UUID studentId) {
        return jdbc.sql("select id, version_id, status, started_at, completed_at from questionnaire_session where student_id = :s")
                .param("s", studentId).query((rs, n) -> {
                    Map<String, Object> q = row(rs);
                    UUID sid = rs.getObject("id", UUID.class);
                    Definition def = versions.get(rs.getInt("version_id")).definition();
                    List<Map<String, Object>> answers = new ArrayList<>();
                    jdbc.sql("select question_id, value, answered_at from questionnaire_answer where session_id = :s order by id").param("s", sid)
                            .query(r2 -> {
                                Map<String, Object> a = new LinkedHashMap<>();
                                a.put("questionId", r2.getString("question_id"));
                                a.put("text", def.question(r2.getString("question_id")).map(Definition.QuestionDef::text).orElse("?"));
                                a.put("value", r2.getString("value"));
                                a.put("answeredAt", Db.inst(r2, "answered_at"));
                                answers.add(a);
                            });
                    q.put("answers", answers);
                    return q;
                }).optional().orElse(null);
    }

    /** Notifications with their attempt history. Bodies hold link markers, never real links. */
    public List<Map<String, Object>> notifications(UUID studentId, String status, String channel, int limit) {
        StringBuilder where = new StringBuilder(" where 1=1");
        Map<String, Object> p = new HashMap<>();
        if (studentId != null) { where.append(" and n.student_id = :s"); p.put("s", studentId); }
        if (status != null && !status.isBlank()) { where.append(" and n.status = :st"); p.put("st", status); }
        if (channel != null && !channel.isBlank()) { where.append(" and n.channel = :ch"); p.put("ch", channel); }
        p.put("limit", Math.min(Math.max(limit, 1), 500));
        List<Map<String, Object>> list = jdbc.sql("""
                select n.id, n.student_id, s.enrollment_code, s.name as student_name, n.stage, n.purpose, n.recipient_role, n.channel,
                       n.destination, n.rendered_body, n.logical_key, n.manual, n.pause_override, n.fallback_of, n.status,
                       n.due_at, n.attempts, n.provider_message_id, n.created_at, n.sent_at, n.delivered_at, n.last_error, n.status_note
                from notification n join student s on s.id = n.student_id""" + where + " order by n.created_at desc, n.logical_key limit :limit")
                .params(p).query((rs, n) -> row(rs)).list();
        if (list.isEmpty()) return list;
        Map<Object, List<Map<String, Object>>> attempts = new HashMap<>();
        jdbc.sql("select notification_id, attempt_no, attempted_at, result, error_code, provider_reference from notification_attempt where notification_id in (:ids) order by attempt_no")
                .param("ids", list.stream().map(r -> r.get("id")).toList())
                .query(rs -> { attempts.computeIfAbsent(rs.getObject("notification_id", UUID.class), k -> new ArrayList<>()).add(row(rs)); });
        list.forEach(r -> r.put("attemptHistory", attempts.getOrDefault(r.get("id"), List.of())));
        return list;
    }

    public List<Map<String, Object>> attention(UUID studentId, String type, Boolean open) {
        StringBuilder where = new StringBuilder(" where 1=1");
        Map<String, Object> p = new HashMap<>();
        if (studentId != null) { where.append(" and a.student_id = :s"); p.put("s", studentId); }
        if (type != null && !type.isBlank()) { where.append(" and a.type = :t"); p.put("t", type); }
        if (open != null) where.append(open ? " and a.resolved_at is null" : " and a.resolved_at is not null");
        return jdbc.sql("""
                select a.id, a.student_id, s.enrollment_code, s.name as student_name, s.stage, a.type, a.related_key,
                       a.details::text as details, a.opened_at, a.resolved_at, a.resolved_by, a.resolution
                from attention_item a join student s on s.id = a.student_id""" + where + " order by a.resolved_at nulls first, a.opened_at desc limit 500")
                .params(p).query((rs, n) -> row(rs)).list();
    }

    public Map<String, Object> ops() {
        Instant now = clock.now();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("now", now);
        m.put("pendingJobs", count("select count(*) from scheduled_job where status = 'PENDING'"));
        m.put("dueJobs", jdbc.sql("select count(*) from scheduled_job where status = 'PENDING' and due_at <= :now").param("now", Db.ts(now)).query(Long.class).single());
        m.put("oldestDueJobAt", jdbc.sql("select min(due_at) from scheduled_job where status = 'PENDING' and due_at <= :now").param("now", Db.ts(now))
                .query((rs, n) -> Db.inst(rs, "min")).list().stream().filter(java.util.Objects::nonNull).findFirst().orElse(null));
        m.put("runningJobs", count("select count(*) from scheduled_job where status = 'RUNNING'"));
        m.put("failedJobs", count("select count(*) from scheduled_job where status = 'FAILED'"));
        Map<String, Long> byStatus = new LinkedHashMap<>();
        jdbc.sql("select status, count(*) c from notification group by status order by status").query(rs -> { byStatus.put(rs.getString("status"), rs.getLong("c")); });
        m.put("notificationsByStatus", byStatus);
        m.put("retriesScheduled", count("select count(*) from notification where status = 'RETRYABLE_FAILURE'"));
        m.put("totalRetryAttempts", count("select coalesce(sum(greatest(attempts - 1, 0)), 0) from notification"));
        m.put("terminalFailures", count("select count(*) from notification where status = 'PERMANENT_FAILURE'"));
        m.put("openAttention", count("select count(*) from attention_item where resolved_at is null"));
        Map<String, Long> funnel = new LinkedHashMap<>();
        jdbc.sql("select stage, count(*) c from student group by stage").query(rs -> { funnel.put(rs.getString("stage"), rs.getLong("c")); });
        m.put("studentsByStage", funnel);
        return m;
    }

    public List<Map<String, Object>> audit(int limit) {
        return jdbc.sql("select actor, action, target, reason, details::text as details, occurred_at from audit_log order by id desc limit :l")
                .param("l", Math.min(Math.max(limit, 1), 500)).query((rs, n) -> row(rs)).list();
    }

    private long count(String sql) {
        return jdbc.sql(sql).query(Long.class).single();
    }

    /** Generic row -> camelCase map; timestamptz -> Instant; JSON text columns named 'details' are parsed. */
    private Map<String, Object> row(ResultSet rs) throws SQLException {
        Map<String, Object> m = new LinkedHashMap<>();
        var md = rs.getMetaData();
        for (int i = 1; i <= md.getColumnCount(); i++) {
            String col = md.getColumnLabel(i);
            Object v;
            if ("timestamptz".equals(md.getColumnTypeName(i))) v = Db.inst(rs, col);
            else if ("details".equals(col) && rs.getString(i) != null) {
                try { v = json.readValue(rs.getString(i), new TypeReference<Object>() {}); } catch (Exception e) { v = rs.getString(i); }
            } else v = rs.getObject(i);
            if (v instanceof java.sql.Date d) v = d.toLocalDate();
            m.put(camel(col), v);
        }
        return m;
    }

    private static String camel(String s) {
        StringBuilder b = new StringBuilder();
        boolean up = false;
        for (char c : s.toCharArray()) {
            if (c == '_') { up = true; continue; }
            b.append(up ? Character.toUpperCase(c) : c);
            up = false;
        }
        return b.toString();
    }
}
