package com.unimatch.service;

import com.unimatch.exception.ApiException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AuthTokenServiceTest {

    private final AuthTokenService service = new AuthTokenService("secreto-de-prueba-con-mas-de-32-caracteres");

    @Test
    void generatedTokenResolvesToSameUser() {
        String token = service.generate(42L);

        assertThat(service.requireUserId("Bearer " + token)).isEqualTo(42L);
    }

    @Test
    void rejectsTamperedUserId() {
        String token = service.generate(42L);
        String forged = "1" + token.substring(token.indexOf('.'));

        assertThatThrownBy(() -> service.requireUserId("Bearer " + forged)).isInstanceOf(ApiException.class);
    }

    @Test
    void rejectsLegacyMockTokens() {
        assertThatThrownBy(() -> service.requireUserId("Bearer mock-jwt-token-1")).isInstanceOf(ApiException.class);
    }

    @Test
    void rejectsMissingHeader() {
        assertThatThrownBy(() -> service.requireUserId(null)).isInstanceOf(ApiException.class);
    }

    @Test
    void rejectsTokensSignedWithAnotherSecret() {
        String foreign = new AuthTokenService("otro-secreto-distinto-de-mas-de-32-caracteres").generate(42L);

        assertThatThrownBy(() -> service.requireUserId("Bearer " + foreign)).isInstanceOf(ApiException.class);
    }
}
