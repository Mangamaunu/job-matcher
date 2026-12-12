package com.jobmatcher.vacancy;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

/** Checks {@link SalaryRange}. */
public class SalaryRangeValidator implements ConstraintValidator<SalaryRange, Salary> {

	@Override
	public boolean isValid(Salary salary, ConstraintValidatorContext context) {
		if (salary == null || salary.min() == null || salary.max() == null) {
			return true;
		}
		return salary.min().compareTo(salary.max()) <= 0;
	}
}
