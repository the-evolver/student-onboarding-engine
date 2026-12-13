package com.studentonboarding.security;

import com.studentonboarding.student.StudentAuthService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

/**
 * Student app sessions use an opaque bearer token (like a mobile app would), never the admin cookie.
 * Only applied to /api/student/**; the principal is the student's UUID.
 */
public class StudentTokenFilter extends OncePerRequestFilter {
    private final StudentAuthService auth;

    public StudentTokenFilter(StudentAuthService auth) { this.auth = auth; }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/api/student/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain) throws ServletException, IOException {
        SecurityContextHolder.clearContext();   // never let an admin cookie session act on student routes
        String h = req.getHeader("Authorization");
        if (h != null && h.startsWith("Bearer ")) {
            auth.authenticate(h.substring(7).trim()).ifPresent(id -> {
                var a = new UsernamePasswordAuthenticationToken(id, null, List.of(new SimpleGrantedAuthority("ROLE_STUDENT")));
                SecurityContextHolder.getContext().setAuthentication(a);
            });
        }
        chain.doFilter(req, res);
    }
}
