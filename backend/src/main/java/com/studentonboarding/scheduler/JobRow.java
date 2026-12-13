package com.studentonboarding.scheduler;

import com.studentonboarding.common.Db;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.util.UUID;

public record JobRow(UUID id, UUID studentId, String stage, String kind, int round, String logicalKey,
                     Instant anchorAt, Instant nominalDueAt, Instant dueAt, String status, String leaseOwner,
                     Instant leaseUntil, int attempts, String payload) {

    public static final String ROUND = "ROUND";
    public static final String ESCALATION = "ESCALATION";
    public static final String LOG_CHECK = "LOG_CHECK";

    public static final String COLS = """
            id, student_id, stage, kind, round, logical_key, anchor_at, nominal_due_at, due_at, status,
            lease_owner, lease_until, attempts, payload::text as payload""";

    public static final RowMapper<JobRow> MAPPER = (rs, n) -> new JobRow(
            rs.getObject("id", UUID.class), rs.getObject("student_id", UUID.class), rs.getString("stage"),
            rs.getString("kind"), rs.getInt("round"), rs.getString("logical_key"), Db.inst(rs, "anchor_at"),
            Db.inst(rs, "nominal_due_at"), Db.inst(rs, "due_at"), rs.getString("status"), rs.getString("lease_owner"),
            Db.inst(rs, "lease_until"), rs.getInt("attempts"), rs.getString("payload"));
}
