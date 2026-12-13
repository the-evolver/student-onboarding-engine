package com.studentonboarding.admin;

import com.studentonboarding.common.ApiException;
import com.studentonboarding.common.AppClock;
import com.studentonboarding.common.AuditService;
import com.studentonboarding.common.Db;
import com.studentonboarding.parent.ParentFormController.FieldValidationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Creates CROs and PROSPECT students (the records a payment or trial later enrolls). Works in every mode;
 * in production these would normally be synced from the CRM, this is the manual/admin entry point.
 */
@Service
public class ProspectService {
    public record CroRequest(String name, String phone, String email) {}
    public record ParentInput(String name, String phone, String email) {}
    public record ProspectRequest(String name, String loginId, UUID croId, UUID existingParentId, ParentInput parent) {}

    static final Pattern PHONE = Pattern.compile("^\\+[1-9][0-9]{9,14}$");
    static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    static final Pattern LOGIN = Pattern.compile("^[a-z0-9_]{3,30}$");
    private static final String PW_ALPHABET = "abcdefghjkmnpqrstuvwxyzABCDEFGHJKMNPQRSTUVWXYZ23456789";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcClient jdbc;
    private final AppClock clock;
    private final AuditService audit;
    private final PasswordEncoder encoder;

    public ProspectService(JdbcClient jdbc, AppClock clock, AuditService audit, PasswordEncoder encoder) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.audit = audit;
        this.encoder = encoder;
    }

    @Transactional
    public Map<String, Object> createCro(CroRequest r, String actor) {
        Map<String, String> errors = new TreeMap<>();
        String name = trim(r.name()), phone = phone(r.phone()), email = email(r.email());
        if (name == null || name.length() < 2 || name.length() > 100) errors.put("name", "is required (2-100 characters)");
        if (phone != null && !PHONE.matcher(phone).matches()) errors.put("phone", "must be in international format, e.g. +919812345678");
        if (email == null || !EMAIL.matcher(email).matches()) errors.put("email", "a valid email is required (CRO alerts go there)");
        if (!errors.isEmpty()) throw new FieldValidationException(errors);
        UUID id = UUID.randomUUID();
        jdbc.sql("insert into cro(id, name, phone, email, created_at) values (:id, :n, :p, :e, :now)")
                .param("id", id).param("n", name).param("p", phone).param("e", email).param("now", Db.ts(clock.now())).update();
        audit.record(actor, "CREATE_CRO", id.toString(), null, Map.of("name", name));
        return Map.of("id", id, "name", name);
    }

    /**
     * @param fixedPassword null = generate a random initial password (returned once, stored only as a hash).
     */
    @Transactional
    public Map<String, Object> createProspect(ProspectRequest r, String fixedPassword, String actor) {
        Map<String, String> errors = new TreeMap<>();
        String name = trim(r.name()), login = trim(r.loginId());
        if (name == null || name.length() < 2 || name.length() > 100) errors.put("name", "is required (2-100 characters)");
        if (login == null || !LOGIN.matcher(login).matches()) errors.put("loginId", "3-30 characters: a-z, 0-9, _");
        if (r.croId() == null) errors.put("croId", "choose a CRO");
        else if (jdbc.sql("select count(*) from cro where id = :id").param("id", r.croId()).query(Integer.class).single() == 0) errors.put("croId", "unknown CRO");

        String pName = null, pPhone = null, pEmail = null;
        if (r.existingParentId() != null) {
            if (jdbc.sql("select count(*) from parent where id = :id").param("id", r.existingParentId()).query(Integer.class).single() == 0)
                errors.put("existingParentId", "unknown parent");
        } else {
            ParentInput p = r.parent() == null ? new ParentInput(null, null, null) : r.parent();
            pName = trim(p.name()); pPhone = phone(p.phone()); pEmail = email(p.email());
            if (pName == null || pName.length() < 2) errors.put("parent.name", "is required");
            if (pPhone == null || !PHONE.matcher(pPhone).matches()) errors.put("parent.phone", "must be in international format, e.g. +919812345678");
            if (pEmail != null && !EMAIL.matcher(pEmail).matches()) errors.put("parent.email", "is not a valid email");
        }
        if (!errors.isEmpty()) throw new FieldValidationException(errors);
        if (jdbc.sql("select count(*) from student where login_id = :l").param("l", login).query(Integer.class).single() > 0)
            throw new FieldValidationException(Map.of("loginId", "is already taken"));

        Instant now = clock.now();
        UUID parentId = r.existingParentId();
        if (parentId == null) {
            parentId = UUID.randomUUID();
            jdbc.sql("insert into parent(id, name, phone, email, created_at) values (:id, :n, :p, :e, :now)")
                    .param("id", parentId).param("n", pName).param("p", pPhone).param("e", pEmail).param("now", Db.ts(now)).update();
        }
        String password = fixedPassword != null ? fixedPassword : randomPassword();
        long n = jdbc.sql("select nextval('enrollment_code_seq')").query(Long.class).single();
        String code = "STU-" + n;
        UUID id = UUID.randomUUID();
        try {
            jdbc.sql("""
                    insert into student(id, enrollment_code, name, parent_id, cro_id, stage, login_id, password_hash, created_at)
                    values (:id, :c, :n, :p, :cro, 'PROSPECT', :l, :h, :now)""")
                    .param("id", id).param("c", code).param("n", name).param("p", parentId).param("cro", r.croId())
                    .param("l", login).param("h", encoder.encode(password)).param("now", Db.ts(now)).update();
        } catch (DataIntegrityViolationException e) {
            throw ApiException.conflict("DUPLICATE", "Login id or enrollment code already exists");
        }
        audit.record(actor, "CREATE_PROSPECT", id.toString(), null,
                Map.of("enrollmentCode", code, "sibling", r.existingParentId() != null));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("enrollmentCode", code);
        m.put("loginId", login);
        m.put("initialPassword", password);   // shown once to the admin; only the hash is stored
        return m;
    }

    private static String randomPassword() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 12; i++) sb.append(PW_ALPHABET.charAt(RANDOM.nextInt(PW_ALPHABET.length())));
        return sb.toString();
    }

    private static String trim(String s) { return s == null || s.isBlank() ? null : s.trim(); }
    private static String phone(String s) { String t = trim(s); return t == null ? null : t.replaceAll("[\\s\\-()]", ""); }
    private static String email(String s) { String t = trim(s); return t == null ? null : t.toLowerCase(); }
}
