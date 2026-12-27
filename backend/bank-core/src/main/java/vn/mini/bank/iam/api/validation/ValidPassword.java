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
import java.util.List;
import vn.mini.bank.iam.domain.PasswordPolicy;

/**
 * Mật khẩu theo {@link PasswordPolicy}. Mỗi vi phạm là một lỗi riêng, {@code message} chính là mã
 * quy tắc (không chứa giá trị người dùng nhập). null do {@code @NotNull} xử lý.
 */
@Documented
@Constraint(validatedBy = ValidPassword.Validator.class)
@Target({ElementType.FIELD, ElementType.RECORD_COMPONENT, ElementType.PARAMETER})
@Retention(RetentionPolicy.RUNTIME)
public @interface ValidPassword {

    String message() default "PASSWORD_INVALID";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    class Validator implements ConstraintValidator<ValidPassword, String> {
        @Override
        public boolean isValid(String value, ConstraintValidatorContext ctx) {
            if (value == null) {
                return true;
            }
            List<String> violations = PasswordPolicy.violations(value);
            if (violations.isEmpty()) {
                return true;
            }
            ctx.disableDefaultConstraintViolation();
            violations.forEach(rule ->
                    ctx.buildConstraintViolationWithTemplate(rule).addConstraintViolation());
            return false;
        }
    }
}
