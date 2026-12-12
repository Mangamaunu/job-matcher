package com.jobmatcher.vacancy;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Requires {@link Salary#min()} not to exceed {@link Salary#max()} when both are present. */
@Documented
@Constraint(validatedBy = SalaryRangeValidator.class)
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface SalaryRange {

	String message() default "min must not be greater than max";

	Class<?>[] groups() default {};

	Class<? extends Payload>[] payload() default {};
}
