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
import java.nio.charset.StandardCharsets;
import vn.mini.bank.iam.domain.IamLimits;

/**
 * Chỉ chặn mật khẩu quá {@link IamLimits#PASSWORD_MAX_BYTES} byte (chống DoS bcrypt) khi đăng nhập;
 * <b>không</b> kiểm độ mạnh để không lộ chính sách và không khóa nhầm người dùng cũ (DD §3.1).
 */
@Documented
@Constraint(validatedBy = PasswordWithinLimit.Validator.class)
@Target({ElementType.FIELD, ElementType.RECORD_COMPONENT, ElementType.PARAMETER})
@Retention(RetentionPolicy.RUNTIME)
public @interface PasswordWithinLimit {

    String message() default "PASSWORD_TOO_LONG";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    class Validator implements ConstraintValidator<PasswordWithinLimit, String> {
        @Override
        public boolean isValid(String value, ConstraintValidatorContext ctx) {
            return value == null
                    || value.getBytes(StandardCharsets.UTF_8).length
                            <= IamLimits.PASSWORD_MAX_BYTES;
        }
    }
}
