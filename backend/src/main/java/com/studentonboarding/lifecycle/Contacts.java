package com.studentonboarding.lifecycle;

/** Destinations for the three recipient roles of one student. */
public record Contacts(String parentName, String parentPhone, String parentEmail,
                       String croName, String croPhone, String croEmail, String studentPhone) {}
