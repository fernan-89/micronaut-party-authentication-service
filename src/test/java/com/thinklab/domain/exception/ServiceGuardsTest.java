package com.thinklab.domain.exception;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ServiceGuardsTest {

    @Test
    @DisplayName("DuplicateUserException carries the default or a custom code")
    void duplicate() {
        assertEquals("ERR-USR-00409", new DuplicateUserException("dup").getErrorCode());
        assertEquals("ERR-CUSTOM", new DuplicateUserException("ERR-CUSTOM", "dup").getErrorCode());
    }
}
