package com.studentonboarding.common;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExternalDatabaseConfigTest {
    @Test
    void parsesNeonStyleUrl() {
        var j = ExternalDatabaseConfig.parse("postgresql://app_user:p%40ss%3Aword@ep-cool-1.ap-southeast-1.aws.neon.tech/neondb?sslmode=require&channel_binding=require");
        assertThat(j.url()).isEqualTo("jdbc:postgresql://ep-cool-1.ap-southeast-1.aws.neon.tech/neondb?sslmode=require");
        assertThat(j.username()).isEqualTo("app_user");
        assertThat(j.password()).isEqualTo("p@ss:word");
    }

    @Test
    void keepsPortAndDefaultsToSsl() {
        var j = ExternalDatabaseConfig.parse("postgres://u:pw@db.internal:6543/app");
        assertThat(j.url()).isEqualTo("jdbc:postgresql://db.internal:6543/app?sslmode=require");
    }

    @Test
    void plusInPasswordIsLiteralNotASpace() {
        var j = ExternalDatabaseConfig.parse("postgresql://u:ab+cd%2Fe@host/db");
        assertThat(j.password()).isEqualTo("ab+cd/e");
    }

    @Test
    void rejectsMissingDatabase() {
        assertThatThrownBy(() -> ExternalDatabaseConfig.parse("postgresql://u:p@host")).isInstanceOf(IllegalStateException.class);
    }
}
