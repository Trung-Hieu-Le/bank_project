package vn.mini.bank.iam.api.validation;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import vn.mini.bank.iam.domain.DisplayName;

/** Họ tên theo {@link DisplayName}. Tùy chọn: null và chuỗi rỗng đều hợp lệ. */
@Documented
@Constraint(validatedBy = ValidDisplayName.Validator.class)
@Target({ElementType.FIELD, ElementType.RECORD_COMPONENT, ElementType.PARAMETER})
@Retention(RetentionPolicy.RUNTIME)
public @interface ValidDisplayName {

    String message() default "DISPLAY_NAME_INVALID";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    class Validator implements ConstraintValidator<ValidDisplayName, String> {
        @Override
        public boolean isValid(String value, ConstraintValidatorContext ctx) {
            String rule = DisplayName.violation(value);
            if (rule == null) {
                return true;
            }
            ctx.disableDefaultConstraintViolation();
            ctx.buildConstraintViolationWithTemplate(rule).addConstraintViolation();
            return false;
        }
    }
}
