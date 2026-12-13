package com.studentonboarding.common;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/** Client-side routes of the single-page frontend are served index.html. */
@Controller
public class SpaController {
    @GetMapping({"/", "/login", "/admin", "/admin/**", "/onboard/**", "/app", "/app/**"})
    public String index() {
        return "forward:/index.html";
    }
}
