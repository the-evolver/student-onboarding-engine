package com.studentonboarding.lifecycle;

import com.studentonboarding.common.ApiException;
import com.studentonboarding.common.Db;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

@Repository
public class StudentRepository {
    private static final String COLS = """
            id, enrollment_code, name, parent_id, cro_id, student_phone, stage, stage_entered_at,
            paused_at, first_login_at, onboarded_at, apk_code, login_id, version""";

    static final RowMapper<StudentRow> MAPPER = (rs, n) -> new StudentRow(
            rs.getObject("id", UUID.class), rs.getString("enrollment_code"), rs.getString("name"),
            rs.getObject("parent_id", UUID.class), rs.getObject("cro_id", UUID.class), rs.getString("student_phone"),
            Stage.valueOf(rs.getString("stage")), Db.inst(rs, "stage_entered_at"), Db.inst(rs, "paused_at"),
            Db.inst(rs, "first_login_at"), Db.inst(rs, "onboarded_at"), rs.getString("apk_code"),
            rs.getString("login_id"), rs.getInt("version"));

    private final JdbcClient jdbc;

    public StudentRepository(JdbcClient jdbc) { this.jdbc = jdbc; }

    public Optional<StudentRow> find(UUID id) {
        return jdbc.sql("select " + COLS + " from student where id = :id").param("id", id).query(MAPPER).optional();
    }

    public StudentRow get(UUID id) {
        return find(id).orElseThrow(() -> ApiException.notFound("Unknown student"));
    }

    public Optional<StudentRow> findByEnrollmentCode(String code) {
        return jdbc.sql("select " + COLS + " from student where enrollment_code = :c").param("c", code).query(MAPPER).optional();
    }

    public Optional<StudentRow> findByApkCode(String code) {
        return jdbc.sql("select " + COLS + " from student where apk_code = :c").param("c", code).query(MAPPER).optional();
    }

    /**
     * Student-level lock. Every lifecycle change and every dispatch claim takes this row lock first,
     * so a form submission and a reminder send for the same student are serialized.
     */
    public StudentRow lock(UUID id) {
        return jdbc.sql("select " + COLS + " from student where id = :id for update").param("id", id).query(MAPPER)
                .optional().orElseThrow(() -> ApiException.notFound("Unknown student"));
    }

    public Contacts contacts(UUID studentId) {
        return jdbc.sql("""
                select p.name pn, p.phone pp, p.email pe, c.name cn, c.phone cp, c.email ce, s.student_phone sp
                from student s join parent p on p.id = s.parent_id join cro c on c.id = s.cro_id where s.id = :id
                """).param("id", studentId)
                .query((rs, n) -> new Contacts(rs.getString("pn"), rs.getString("pp"), rs.getString("pe"),
                        rs.getString("cn"), rs.getString("cp"), rs.getString("ce"), rs.getString("sp")))
                .single();
    }
}
