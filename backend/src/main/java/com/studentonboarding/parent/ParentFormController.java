package com.studentonboarding.parent;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
public class ParentFormController {
    private final ParentFormService service;

    public ParentFormController(ParentFormService service) { this.service = service; }

    @GetMapping("/api/parent/onboarding/{token}")
    public Map<String, Object> context(@PathVariable String token) {
        return service.context(token);
    }

    @PostMapping("/api/parent/onboarding/{token}")
    public Map<String, Object> submit(@PathVariable String token, @RequestBody ParentFormRequest body) {
        ParentFormRequest normalized = body.normalized();
        return service.submit(token, validate(normalized));
    }

    // Validate AFTER normalisation (spaces/dashes stripped from phones).
    private final jakarta.validation.Validator validator = jakarta.validation.Validation.buildDefaultValidatorFactory().getValidator();

    private ParentFormRequest validate(ParentFormRequest r) {
        var violations = validator.validate(r);
        if (!violations.isEmpty()) {
            Map<String, String> fields = new java.util.TreeMap<>();
            violations.forEach(v -> fields.put(v.getPropertyPath().toString(), v.getMessage()));
            throw new FieldValidationException(fields);
        }
        return r;
    }

    public static class FieldValidationException extends com.studentonboarding.common.ApiException {
        private final Map<String, String> fields;
        public FieldValidationException(Map<String, String> fields) {
            super(org.springframework.http.HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Please correct: " + String.join(", ", fields.keySet()));
            this.fields = fields;
        }
        @Override public Object details() { return fields; }
    }
}
