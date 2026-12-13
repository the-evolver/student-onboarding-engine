package com.studentonboarding.notify;

import com.studentonboarding.common.Db;
import org.springframework.jdbc.core.RowMapper;

import java.time.Instant;
import java.util.UUID;

public record NotificationRow(
        UUID id, UUID jobId, UUID studentId, String stage, Purpose purpose, Role role, Channel channel,
        String destination, String renderedBody, String linkKind, String logicalKey, boolean manual,
        boolean pauseOverride, String status, Instant dueAt, String leaseOwner, Instant leaseUntil, int attempts) {

    public static final String COLS = """
            id, job_id, student_id, stage, purpose, recipient_role, channel, destination, rendered_body, link_kind,
            logical_key, manual, pause_override, status, due_at, lease_owner, lease_until, attempts""";

    public static final RowMapper<NotificationRow> MAPPER = (rs, n) -> new NotificationRow(
            rs.getObject("id", UUID.class), rs.getObject("job_id", UUID.class), rs.getObject("student_id", UUID.class),
            rs.getString("stage"), Purpose.valueOf(rs.getString("purpose")), Role.valueOf(rs.getString("recipient_role")),
            Channel.valueOf(rs.getString("channel")), rs.getString("destination"), rs.getString("rendered_body"),
            rs.getString("link_kind"), rs.getString("logical_key"), rs.getBoolean("manual"), rs.getBoolean("pause_override"),
            rs.getString("status"), Db.inst(rs, "due_at"), rs.getString("lease_owner"), Db.inst(rs, "lease_until"),
            rs.getInt("attempts"));

    /** groupKey:ROLE:CHANNEL -> groupKey. All intents of one round/resend share the group key. */
    public String groupKey() {
        String suffix = ":" + role + ":" + channel;
        return logicalKey.endsWith(suffix) ? logicalKey.substring(0, logicalKey.length() - suffix.length()) : logicalKey;
    }
}
