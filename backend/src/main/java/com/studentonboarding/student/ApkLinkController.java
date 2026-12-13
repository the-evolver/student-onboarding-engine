package com.studentonboarding.student;

import com.studentonboarding.common.AppClock;
import com.studentonboarding.common.Db;
import com.studentonboarding.lifecycle.StudentRepository;
import com.studentonboarding.lifecycle.StudentRow;
import com.studentonboarding.policy.Policy;
import com.studentonboarding.policy.PolicyService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.Optional;

/**
 * Tracked APK download link. A click is recorded as activity only - it is NOT proof of installation and
 * never advances the lifecycle. With a placeholder URL configured we say so instead of pretending an APK exists.
 */
@RestController
public class ApkLinkController {
    private final StudentRepository students;
    private final PolicyService policy;
    private final JdbcClient jdbc;
    private final AppClock clock;

    public ApkLinkController(StudentRepository students, PolicyService policy, JdbcClient jdbc, AppClock clock) {
        this.students = students;
        this.policy = policy;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @GetMapping("/apk/{code}")
    public ResponseEntity<String> download(@PathVariable String code) {
        Optional<StudentRow> s = code.matches("[A-Za-z0-9_-]{8,40}") ? students.findByApkCode(code) : Optional.empty();
        if (s.isEmpty()) return ResponseEntity.status(HttpStatus.NOT_FOUND).contentType(MediaType.TEXT_HTML).body(page("Link not found", "This download link is not valid."));
        jdbc.sql("insert into activity_event(student_id, type, occurred_at, details) values (:s, 'APK_DOWNLOAD_CLICK', :now, '{}'::jsonb)")
                .param("s", s.get().id()).param("now", Db.ts(clock.now())).update();
        Policy p = policy.current().policy();
        if (p.apkIsPlaceholder()) {
            return ResponseEntity.ok().contentType(MediaType.TEXT_HTML).body(page("Demo: no real APK",
                    "This deployment is configured with a placeholder APK URL, so there is nothing to install. "
                            + "Your click was recorded, but a click is not proof of installation. "
                            + "Use the demo Student App (/app) to simulate an authenticated first login."));
        }
        return ResponseEntity.status(HttpStatus.FOUND).header(HttpHeaders.LOCATION, URI.create(p.apkUrl()).toString()).build();
    }

    private static String page(String title, String body) {
        return "<!doctype html><html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width'>"
                + "<title>" + title + "</title><style>body{font-family:system-ui;max-width:32rem;margin:3rem auto;padding:0 1rem;color:#222}</style>"
                + "</head><body><h1>" + title + "</h1><p>" + body + "</p></body></html>";
    }
}
