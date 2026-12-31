package com.circleup.expense_service.util;

import static java.lang.annotation.ElementType.FIELD;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

import java.lang.annotation.Retention;
import java.lang.annotation.Target;
import java.math.BigDecimal;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;

/**
 * At most two meaningful decimals and at most {@link #integerDigits()} whole digits, so the
 * value fits its NUMERIC(p,2) column without rounding. Trailing zeros do not count: 10.5 and
 * 10.500 are accepted, 10.005 is not. (Bean Validation's {@code @Digits} counts trailing zeros.)
 * Null is accepted; use {@code @NotNull} where a value is required.
 */
@Target(FIELD)
@Retention(RUNTIME)
@Constraint(validatedBy = TwoDecimals.Validator.class)
public @interface TwoDecimals {

    int integerDigits();

    String message();

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    class Validator implements ConstraintValidator<TwoDecimals, BigDecimal> {

        private int integerDigits;

        @Override
        public void initialize(TwoDecimals annotation) {
            this.integerDigits = annotation.integerDigits();
        }

        @Override
        public boolean isValid(BigDecimal value, ConstraintValidatorContext context) {
            if (value == null) {
                return true;
            }
            BigDecimal stripped = value.stripTrailingZeros();
            int wholeDigits = stripped.precision() - stripped.scale();
            return Money.hasAtMostTwoDecimals(value) && wholeDigits <= integerDigits;
        }
    }
}
