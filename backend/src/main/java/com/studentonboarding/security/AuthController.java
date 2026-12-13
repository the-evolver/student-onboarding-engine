package com.studentonboarding.security;

import com.studentonboarding.common.ApiException;
import com.studentonboarding.common.AppClock;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/** Admin session login (JSON). Session id is rotated on login (fixation protection). */
@RestController
@RequestMapping("/api/auth")
public class AuthController {
    public record LoginRequest(String username, String password) {}

    private final AuthenticationManager authManager;
    private final SecurityContextRepository repo;
    private final AppClock clock;

    public AuthController(AuthenticationManager authManager, SecurityContextRepository repo, AppClock clock) {
        this.authManager = authManager;
        this.repo = repo;
        this.clock = clock;
    }

    @GetMapping("/me")
    public Map<String, Object> me(HttpServletRequest req, HttpServletResponse res) {
        SecurityContext ctx = repo.loadDeferredContext(req).get();
        Authentication a = ctx.getAuthentication();
        Map<String, Object> m = new LinkedHashMap<>();
        boolean admin = a != null && a.isAuthenticated() && a.getAuthorities().stream().anyMatch(g -> g.getAuthority().equals("ROLE_ADMIN"));
        m.put("authenticated", admin);
        m.put("username", admin ? a.getName() : null);
        m.put("demo", clock.isDemo());
        return m;
    }

    @PostMapping("/login")
    public Map<String, Object> login(@RequestBody LoginRequest body, HttpServletRequest req, HttpServletResponse res) {
        Authentication a;
        try {
            a = authManager.authenticate(UsernamePasswordAuthenticationToken.unauthenticated(body.username(), body.password()));
        } catch (AuthenticationException e) {
            throw ApiException.unauthorized("Invalid username or password");
        }
        req.getSession(true);
        req.changeSessionId();
        SecurityContext ctx = SecurityContextHolder.createEmptyContext();
        ctx.setAuthentication(a);
        SecurityContextHolder.setContext(ctx);
        repo.saveContext(ctx, req, res);
        return Map.of("authenticated", true, "username", a.getName());
    }

    @PostMapping("/logout")
    public Map<String, Object> logout(HttpServletRequest req) {
        var s = req.getSession(false);
        if (s != null) s.invalidate();
        SecurityContextHolder.clearContext();
        return Map.of("authenticated", false);
    }
}
