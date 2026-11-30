package com.firstaidkit.infrastructure.validation;

import com.firstaidkit.controller.dto.drug.DrugCreateRequest;
import org.junit.jupiter.api.Test;

import java.time.YearMonth;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The month is Poland's, not the server's: the validator reads it from {@code DateUtils.startOfToday()}.
 * Which side of a UTC midnight a run falls on cannot be pinned here without a clock, so this checks the
 * rule itself against the Polish month.
 */
class NotBeforeCurrentMonthValidatorTest {

    private final NotBeforeCurrentMonthValidator validator = new NotBeforeCurrentMonthValidator();
    private final YearMonth polishMonth = YearMonth.now(ZoneId.of("Europe/Warsaw"));

    private boolean valid(YearMonth month) {
        return validator.isValid(DrugCreateRequest.builder()
            .expirationYear(month.getYear())
            .expirationMonth(month.getMonthValue())
            .build(), null);
    }

    @Test
    void shouldAcceptTheCurrentPolishMonthAndLater() {
        assertTrue(valid(polishMonth));
        assertTrue(valid(polishMonth.plusMonths(1)));
        assertTrue(valid(polishMonth.plusYears(1).withMonth(1)));
    }

    @Test
    void shouldLeaveAMonthOutOfRangeToTheFieldsOwnCheck() {
        // YearMonth.of(year, 13) throws, which used to surface as a 500 instead of the field's 400.
        assertTrue(validator.isValid(DrugCreateRequest.builder()
            .expirationYear(polishMonth.getYear()).expirationMonth(13).build(), null));
        assertTrue(validator.isValid(DrugCreateRequest.builder()
            .expirationYear(polishMonth.getYear()).expirationMonth(0).build(), null));
    }

    @Test
    void shouldRefuseAnEarlierMonth() {
        assertFalse(valid(polishMonth.minusMonths(1)));
        assertFalse(valid(polishMonth.minusYears(1).withMonth(12)));
    }
}
