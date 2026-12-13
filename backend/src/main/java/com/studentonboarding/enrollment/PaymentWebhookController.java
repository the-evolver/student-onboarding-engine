package com.studentonboarding.enrollment;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.studentonboarding.common.ApiException;
import com.studentonboarding.common.Hashing;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;

/**
 * Mock payment gateway webhook. Body:
 * {"eventId","type":"payment.succeeded","paymentId","status":"SUCCEEDED","enrollmentCode","programKey"}
 */
@RestController
public class PaymentWebhookController {
    private final WebhookSigner signer;
    private final EnrollmentService enrollment;
    private final ObjectMapper json;

    public PaymentWebhookController(WebhookSigner signer, EnrollmentService enrollment, ObjectMapper json) {
        this.signer = signer;
        this.enrollment = enrollment;
        this.json = json;
    }

    @PostMapping(path = "/api/webhooks/payment", consumes = "application/json")
    public EnrollmentService.Result payment(@RequestBody byte[] raw,
                                            @RequestHeader(value = "X-Signature", required = false) String signature) {
        if (!signer.verify(raw, signature)) throw ApiException.unauthorized("Invalid or missing webhook signature");
        JsonNode n;
        try { n = json.readTree(raw); } catch (Exception e) { throw ApiException.badRequest("MALFORMED_REQUEST", "Body is not valid JSON"); }
        String eventId = text(n, "eventId"), type = text(n, "type"), paymentId = text(n, "paymentId"),
                status = text(n, "status"), code = text(n, "enrollmentCode");
        String program = n.hasNonNull("programKey") ? n.get("programKey").asText() : EnrollmentService.DEFAULT_PROGRAM;
        if (!"payment.succeeded".equals(type) || !"SUCCEEDED".equals(status)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "PAYMENT_NOT_SUCCESSFUL",
                    "Only successful payment events start onboarding (type=" + type + ", status=" + status + ")");
        }
        return enrollment.enrollFromPayment(eventId, paymentId, code, program,
                Hashing.sha256Hex(new String(raw, StandardCharsets.UTF_8)));
    }

    private static String text(JsonNode n, String field) {
        if (!n.hasNonNull(field) || n.get(field).asText().isBlank() || n.get(field).asText().length() > 200) {
            throw ApiException.badRequest("MALFORMED_REQUEST", "Field '" + field + "' is required");
        }
        return n.get(field).asText();
    }
}
