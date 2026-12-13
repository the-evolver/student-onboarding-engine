package com.studentonboarding.parent;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Only what onboarding needs. Phones are E.164 (+91XXXXXXXXXX); spaces/dashes are stripped first. */
public record ParentFormRequest(
        @NotBlank @Size(min = 2, max = 100) String studentName,
        @Pattern(regexp = "^$|^\\+[1-9][0-9]{9,14}$", message = "must be in international format, e.g. +919812345678") String studentPhone,
        @NotBlank @Size(min = 2, max = 100) String parentName,
        @NotBlank @Pattern(regexp = "^\\+[1-9][0-9]{9,14}$", message = "must be in international format, e.g. +919812345678") String parentPhone,
        @NotBlank @Email @Size(max = 200) String parentEmail,
        @AssertTrue(message = "parent confirmation is required") boolean consent) {

    public ParentFormRequest normalized() {
        return new ParentFormRequest(trim(studentName), phone(studentPhone), trim(parentName), phone(parentPhone),
                trim(parentEmail) == null ? null : trim(parentEmail).toLowerCase(), consent);
    }

    private static String trim(String s) { return s == null ? null : s.trim(); }
    private static String phone(String s) { return s == null ? "" : s.replaceAll("[\\s\\-()]", ""); }
}
