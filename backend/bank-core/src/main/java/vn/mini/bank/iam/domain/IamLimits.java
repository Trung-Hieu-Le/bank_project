package vn.mini.bank.iam.domain;

/**
 * Giới hạn dùng chung (DD §3.1): nguồn duy nhất cho DTO, domain và kiểm với schema. DDL là SQL tĩnh
 * nên được giữ khớp bằng {@code LimitsMatchSchemaTest}.
 */
public final class IamLimits {

    public static final int PHONE_INPUT_MAX = 20;
    public static final int PHONE_E164_LENGTH = 12;
    public static final int PASSWORD_MIN_CHARS = 8;
    public static final int PASSWORD_MAX_BYTES = 72;
    public static final int PASSWORD_HASH_LENGTH = 60;
    public static final int DISPLAY_NAME_MAX = 100;
    public static final int REFRESH_TOKEN_LENGTH = 43;

    private IamLimits() {}
}
