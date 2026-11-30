package com.firstaidkit.infrastructure.logging;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LogMaskTest {

    @Test
    void shouldKeepTheFirstLetterAndTheDomainOnly() {
        assertEquals("j***@gmail.com", LogMask.email("jan.kowalski@gmail.com"));
    }

    @Test
    void shouldNeverPrintSomethingThatIsNotAnAddress() {
        assertEquals("***", LogMask.email("no-at-sign"));
        assertEquals("***", LogMask.email("@only-domain.pl"));
        assertEquals("null", LogMask.email(null));
    }
}
