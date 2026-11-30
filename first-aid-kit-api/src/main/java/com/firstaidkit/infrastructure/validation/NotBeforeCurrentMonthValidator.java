package com.firstaidkit.infrastructure.validation;

import com.firstaidkit.controller.dto.drug.DrugCreateRequest;
import com.firstaidkit.infrastructure.util.DateUtils;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

import java.time.YearMonth;

public class NotBeforeCurrentMonthValidator implements ConstraintValidator<NotBeforeCurrentMonth, DrugCreateRequest> {

    @Override
    public boolean isValid(DrugCreateRequest request, ConstraintValidatorContext context) {
        if (request == null) return true;

        Integer year = request.getExpirationYear();
        Integer month = request.getExpirationMonth();

        if (year == null || month == null) return true;
        // Out of range is the field's own @Min/@Max error; YearMonth.of would throw and answer 500.
        if (month < 1 || month > 12) return true;

        // The month in Poland, like DateUtils: on a UTC server the 1st of the month began an hour or
        // two later, so for that window last month still passed as "not before the current one".
        return !YearMonth.of(year, month).isBefore(YearMonth.from(DateUtils.startOfToday()));
    }
}
